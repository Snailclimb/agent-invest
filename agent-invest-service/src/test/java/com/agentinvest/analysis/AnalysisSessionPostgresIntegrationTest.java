package com.agentinvest.analysis;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.analysis.verification.AnalysisVerdictService;
import com.agentinvest.mcp.McpToolResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Testcontainers
@SpringBootTest(classes = AnalysisSessionPostgresIntegrationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "mybatis-plus.mapper-locations=classpath:/mapper/AnalysisSessionMapper.xml")
class AnalysisSessionPostgresIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withEnv("POSTGRES_USER", "agentinvest").withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "analysis_test").withExposedPorts(5432);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost()
                + ":" + POSTGRES.getMappedPort(5432) + "/analysis_test");
        registry.add("spring.datasource.username", () -> "agentinvest");
        registry.add("spring.datasource.password", () -> "test-only");
    }

    @Autowired private AnalysisSessionService sessions;
    @Autowired private DataSource dataSource;
    @Autowired private com.agentinvest.analysis.mapper.AnalysisSessionMapper mapper;
    @MockitoBean private AnalysisVerdictService verdicts;
    private JdbcTemplate jdbc;

    @BeforeEach
    void schema() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS analysis_session");
        jdbc.execute("""
                CREATE TABLE analysis_session (
                    id VARCHAR(64) PRIMARY KEY, user_id BIGINT, stock_code VARCHAR(20), stock_name VARCHAR(100),
                    strategy_id BIGINT, user_query TEXT, session_status VARCHAR(20), analysis_mode VARCHAR(20),
                    outputs JSONB, debate_history JSONB, tool_evidence JSONB, total_tokens INT, total_cost NUMERIC,
                    started_at TIMESTAMP, completed_at TIMESTAMP, created_at TIMESTAMP
                )
                """);
        ReflectionTestUtils.setField(sessions, "createdTimeoutSeconds", 60L);
        ReflectionTestUtils.setField(sessions, "cleanupBatchSize", 200);
    }

    private AnalysisContext context(String id) {
        var context = AnalysisContext.builder().sessionId(id).userId(42L).stockCode("600000")
                .targetRoles(List.of("TECHNICAL_ANALYST")).build();
        context.addAgentOutput(AgentRole.TECHNICAL_ANALYST,
                AgentOutput.success(AgentRole.TECHNICAL_ANALYST, "技术正文", "技术摘要"));
        return context;
    }

    @Test
    void deletionKeepsActiveSessionsAndOtherOwners() {
        jdbc.execute("CREATE TABLE analysis_verification (session_id VARCHAR(64))");
        jdbc.execute("CREATE TABLE analysis_verdict (session_id VARCHAR(64))");
        for (String state : List.of("CREATED", "RUNNING", "COMPLETED", "FAILED", "CANCELLED")) {
            jdbc.update("INSERT INTO analysis_session(id,user_id,stock_code,session_status) VALUES (?,42,'600000',?)", state, state);
        }
        jdbc.update("INSERT INTO analysis_session(id,user_id,stock_code,session_status) VALUES ('other',43,'600000','COMPLETED')");
        for (String active : List.of("CREATED", "RUNNING")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> sessions.deleteBySessionIdAndUserId(active, 42L))
                    .isInstanceOf(com.agentinvest.common.exception.BusinessException.class)
                    .hasMessageContaining("请先取消");
        }
        sessions.deleteBySessionIdAndUserId("FAILED", 42L);
        assertThat(sessions.deleteByUserIdAndStockCode(42L, "600000")).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT id FROM analysis_session", String.class))
                .containsExactlyInAnyOrder("CREATED", "RUNNING", "other");
    }

    @Test
    void abandonedRunningRecoveryPreservesActiveAndTerminalRowsAndRejectsLateCompletion() {
        for (String id : List.of("abandoned", "active", "completed")) {
            sessions.createSession(context(id));
            assertThat(sessions.markRunning(id)).isTrue();
        }
        assertThat(sessions.markCompleted(context("completed"))).isTrue();
        jdbc.update("UPDATE analysis_session SET started_at = ? WHERE id IN ('abandoned', 'completed')",
                LocalDateTime.ofInstant(NOW.minus(Duration.ofHours(4)), ZoneOffset.UTC));
        assertThat(sessions.expireRunningSessions()).containsExactly("abandoned");
        assertThat(sessions.expireRunningSessions()).isEmpty();
        assertThat(sessions.markCompleted(context("abandoned"))).isFalse();
        assertThat(jdbc.queryForObject("SELECT session_status FROM analysis_session WHERE id = 'active'", String.class)).isEqualTo("RUNNING");
        assertThat(jdbc.queryForObject("SELECT session_status FROM analysis_session WHERE id = 'completed'", String.class)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT outputs->>'failureCode' FROM analysis_session WHERE id = 'abandoned'", String.class)).isEqualTo("EXECUTION_ABANDONED");
    }

    @Test
    void executionSnapshotSurvivesJsonbRoundTripAndDoesNotPersistRawCredentials() {
        var context = context("execution-snapshot");
        context.getExecutionAudit().captureText("skill:frozen", "version-one authorization=private-key");
        sessions.createSession(context);
        assertThat(sessions.markRunning(context.getSessionId())).isTrue();
        assertThat(sessions.markCompleted(context)).isTrue();
        String stored = jdbc.queryForObject("SELECT outputs->'executionSnapshot' FROM analysis_session WHERE id = ?",
                String.class, context.getSessionId());
        assertThat(stored).contains("schemaVersion", "version-one", "sha256", "replaySupported")
                .doesNotContain("private-key");
    }

    @ParameterizedTest
    @EnumSource(AnalysisCapacityException.Reason.class)
    void capacityFailureCommitsBeforeErrorEventAndNeverStartsModel(AnalysisCapacityException.Reason reason)
            throws Exception {
        var properties = new AnalysisCapacityProperties();
        properties.setMaxConcurrent(1);
        properties.setQueueCapacity(reason == AnalysisCapacityException.Reason.ANALYSIS_CAPACITY_FULL ? 0 : 1);
        properties.setQueueTimeout(Duration.ofMillis(200));
        var metrics = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var executor = new AnalysisTaskExecutor(properties, metrics);
        var occupied = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        var engine = mock(AgentOrchestrator.class);
        var memory = mock(MemoryStorePort.class);
        var mcp = mock(McpToolResolver.class);
        var context = context("capacity-failure");
        context.setAgentOutputs(Map.of());
        context.setCoreTheses(Map.of());
        var runtime = new AnalysisSession(context);
        var persistedAtError = new CopyOnWriteArrayList<String>();
        var messages = new CopyOnWriteArrayList<AgentMessage>();
        try {
            executor.submit(() -> {
                occupied.countDown();
                try {
                    release.await();
                } catch (InterruptedException expectedOnShutdown) {
                    Thread.currentThread().interrupt();
                }
            }, error -> { throw new AssertionError(error); });
            assertThat(occupied.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            sessions.createSession(context);
            var service = new AnalysisExecutionService(engine, sessions, new ExecutionEventPublisher(), memory,
                    mcp, executor, new AnalysisBudgetProperties(), new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
            service.submit(runtime, message -> {
                messages.add(message);
                if (message.getType() == AgentMessage.MessageType.AGENT_ERROR && message.getRole() == null) {
                    persistedAtError.add(jdbc.queryForObject("""
                            SELECT session_status || ':' || (outputs->>'failureCode')
                            FROM analysis_session WHERE id = 'capacity-failure'
                            """, String.class));
                }
            }, closed::countDown);
            if (reason == AnalysisCapacityException.Reason.ANALYSIS_EXECUTOR_STOPPED) executor.close();
            assertThat(closed.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(persistedAtError).containsExactly("FAILED:" + reason.name());
            assertThat(runtime.getStatus()).isEqualTo(AnalysisSession.SessionStatus.FAILED);
            assertThat(runtime.getSubscribers()).isEmpty();
            assertThat(messages).noneMatch(message -> message.getType() == AgentMessage.MessageType.SESSION_COMPLETE);
            verifyNoInteractions(engine, memory, verdicts);
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> verify(mcp).clearSessionCache(context.getSessionId()));
            assertThat(sessions.markCompleted(context)).isFalse();
            assertThat(sessions.markFailed(context, "迟到失败")).isFalse();
        } finally {
            release.countDown();
            executor.close();
            metrics.close();
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void cancellationCommitsBeforeEventAndStopsQueuedOrRunningWork(boolean queued) throws Exception {
        var properties = new AnalysisCapacityProperties();
        properties.setMaxConcurrent(1);
        properties.setQueueCapacity(1);
        var context = context("cancel");
        sessions.createSession(context);
        var runtime = new AnalysisSession(context);
        var engine = mock(AgentOrchestrator.class);
        when(engine.getSession("cancel")).thenReturn(runtime);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var streamCancelled = new CountDownLatch(1);
        doAnswer(call -> {
            context.getExecutionBudget().guard(reactor.core.publisher.Flux.never()
                    .doOnSubscribe(ignored -> started.countDown())
                    .doOnCancel(streamCancelled::countDown)).blockLast(Duration.ofSeconds(8));
            return null;
        }).when(engine).execute(runtime);
        var memory = mock(MemoryStorePort.class);
        var mcp = mock(McpToolResolver.class);
        var messages = new CopyOnWriteArrayList<AgentMessage>();
        var metrics = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var executor = new AnalysisTaskExecutor(properties, metrics);
        try {
            if (queued) {
                executor.submit(() -> {
                    started.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }, error -> { throw new AssertionError(error); });
            }
            var execution = new AnalysisExecutionService(engine, sessions, new ExecutionEventPublisher(),
                    memory, mcp, executor, new AnalysisBudgetProperties(), metrics);
            var observations = new RuntimeObservations(metrics, 15, 20);
            execution.setObservations(observations);
            var committed = new CopyOnWriteArrayList<String>();
            execution.submit(runtime, message -> {
                messages.add(message);
                if (message.getType() == AgentMessage.MessageType.SESSION_CANCELLED) {
                    committed.add(jdbc.queryForObject("SELECT session_status FROM analysis_session WHERE id='cancel'",
                            String.class));
                }
            }, () -> { });
            assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var inFlight = observations.snapshot().stream().filter(item -> item.id().equals("ANALYSIS"))
                    .findFirst().orElseThrow();
            assertThat(inFlight.active()).isOne();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> execution.cancel(77L, "cancel"))
                    .isInstanceOf(com.agentinvest.common.exception.BusinessException.class);
            var result = execution.cancel(42L, "cancel");
            assertThat(result.status()).isEqualTo("CANCELLED");
            assertThat(result.outputs()).containsKey("agentOutputs");
            assertThat(execution.cancel(42L, "cancel").status()).isEqualTo("CANCELLED");
            assertThat(committed).containsExactly("CANCELLED");
            assertThat(runtime.getSubscribers()).isEmpty();
            if (queued) {
                assertThat(metrics.get("agentinvest.analysis.capacity.queued").gauge().value()).isZero();
                assertThat(context.getFailureCode()).isNull();
                verify(engine, never()).execute(any());
            } else {
                assertThat(streamCancelled.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> verify(mcp).clearSessionCache("cancel"));
            }
            var analysis = observations.snapshot().stream().filter(item -> item.id().equals("ANALYSIS"))
                    .findFirst().orElseThrow();
            assertThat(analysis.active()).isZero();
            assertThat(analysis.activeSince()).isNull();
            assertThat(analysis.counts().get(RuntimeObservations.Outcome.CANCELLED)).isEqualTo(1L);
            if (queued) {
                assertThat(metrics.get("agentinvest.analysis.wall.duration").tag("outcome", "cancelled").timer().count())
                        .isOne();
            }
            assertThat(messages).extracting(AgentMessage::getType)
                    .containsExactly(AgentMessage.MessageType.SESSION_CANCELLED);
            assertThat(sessions.markCompleted(context)).isFalse();
            assertThat(sessions.markFailed(context, "迟到失败")).isFalse();
            verifyNoInteractions(memory, verdicts);
        } finally {
            release.countDown();
            executor.close();
            metrics.close();
        }
    }

    @Test
    void budgetFailurePersistsPartialOutputsSnapshotAndReasonBeforeSendingError() {
        var context = context("budget-failure");
        var partial = AgentOutput.failure(AgentRole.TECHNICAL_ANALYST, "预算中断");
        partial.setFullOutput("已生成的部分分析，未完成");
        context.addAgentOutput(AgentRole.TECHNICAL_ANALYST, partial);
        context.addAgentOutput(AgentRole.RESEARCHER, AgentOutput.success(AgentRole.RESEARCHER, "研究完成正文", "摘要"));
        sessions.createSession(context);
        var runtime = new AnalysisSession(context);
        var engine = mock(AgentOrchestrator.class);
        doAnswer(inv -> {
            context.getExecutionBudget().reserveModelCall();
            context.getExecutionBudget().reserveModelCall();
            return null;
        }).when(engine).execute(runtime);
        var executor = mock(AnalysisTaskExecutor.class);
        doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
                .when(executor).submit(any(), any(), any(), any());
        var properties = new AnalysisBudgetProperties();
        properties.setMaxModelCalls(1);
        var mcp = mock(McpToolResolver.class);
        var service = new AnalysisExecutionService(engine, sessions, new ExecutionEventPublisher(),
                mock(MemoryStorePort.class), mcp, executor, properties,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        var eventSnapshots = new java.util.ArrayList<String>();
        service.submit(runtime, message -> {
            if (message.getRole() == null && message.getType() == AgentMessage.MessageType.AGENT_ERROR) {
                eventSnapshots.add(jdbc.queryForObject("""
                        SELECT session_status || ':' || (outputs->>'failureCode') || ':'
                            || (outputs->'executionBudget'->>'modelCalls') || ':'
                            || (outputs->'executionBudget'->>'finished')
                        FROM analysis_session WHERE id='budget-failure'
                        """, String.class));
            }
        }, () -> { });
        assertThat(eventSnapshots).containsExactly("FAILED:ANALYSIS_MODEL_BUDGET_EXHAUSTED:1:true");
        assertThat(jdbc.queryForObject("SELECT outputs->'agentOutputs'->'TECHNICAL_ANALYST'->>'fullOutput' "
                + "FROM analysis_session WHERE id='budget-failure'", String.class)).isEqualTo("已生成的部分分析，未完成");
        assertThat(jdbc.queryForObject("SELECT outputs->'agentOutputs'->'RESEARCHER'->>'fullOutput' "
                + "FROM analysis_session WHERE id='budget-failure'", String.class)).isEqualTo("研究完成正文");
        assertThat(sessions.markCompleted(context)).isFalse();
        assertThat(runtime.getSubscribers()).isEmpty();
        verify(mcp).clearSessionCache(context.getSessionId());
    }

    @Test
    void completionWaitsForRealDatabaseCommitAndIsReadableInEventCallback() throws Exception {
        var context = context("commit-barrier");
        sessions.createSession(context);
        var runtime = new AnalysisSession(context);
        var executor = mock(AnalysisTaskExecutor.class);
        AtomicReference<Runnable> task = new AtomicReference<>();
        doAnswer(inv -> { task.set(inv.getArgument(1)); return null; })
                .when(executor).submit(any(), any(), any(), any());
        List<AgentMessage> messages = new CopyOnWriteArrayList<>();
        List<String> persistedAtEvent = new CopyOnWriteArrayList<>();
        var events = new ExecutionEventPublisher();
        var memory = mock(MemoryStorePort.class);
        var factory = mock(com.agentinvest.agent.application.AgentFactory.class);
        var analyst = mock(com.agentinvest.agent.core.agent.BaseAgent.class);
        when(factory.getAgent(AgentRole.TECHNICAL_ANALYST)).thenReturn(analyst);
        var initialOutputs = context.getAgentOutputs();
        when(analyst.analyze(any(), any())).thenReturn(initialOutputs.remove(AgentRole.TECHNICAL_ANALYST));
        context.setAgentOutputs(initialOutputs);
        var skills = mock(com.agentinvest.agent.core.port.SkillKnowledgePort.class);
        when(skills.loadSkillKnowledgeForStrategy(any()))
                .thenReturn(com.agentinvest.agent.core.port.SkillKnowledgePort.SkillLoadResult.empty());
        var pipeline = new com.agentinvest.agent.infrastructure.agentscope.react.AgentScopePipelineExecutionStrategy(
                factory, events, new com.agentinvest.agent.infrastructure.agentscope.SupplementalAgentRunner(
                new com.agentinvest.agent.infrastructure.agentscope.SupplementalAgentProperties(), events,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry()));
        var engine = new AgentOrchestrator(new com.agentinvest.agent.application.ExecutionStrategyRegistry(List.of(pipeline)),
                events, memory, skills);
        var service = new AnalysisExecutionService(engine, sessions, events, memory, mock(McpToolResolver.class), executor, new AnalysisBudgetProperties(), new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        service.submit(runtime, message -> {
            messages.add(message);
            if (message.getType() == AgentMessage.MessageType.SESSION_COMPLETE) {
                persistedAtEvent.add(jdbc.queryForObject("""
                        SELECT session_status || ':' || (outputs->'agentOutputs'->'TECHNICAL_ANALYST'->>'fullOutput')
                        FROM analysis_session WHERE id = 'commit-barrier'
                        """, String.class));
            }
        }, () -> { });

        // 独立连接锁住终态行，确保应用真实 UPDATE/COMMIT 尚未完成。
        try (Connection blocker = dataSource.getConnection(); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            blocker.setAutoCommit(false);
            try (var statement = blocker.createStatement()) {
                statement.executeQuery("SELECT id FROM analysis_session WHERE id='commit-barrier' FOR UPDATE").close();
            }
            var running = workers.submit(task.get());
            try {
                await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock' AND query LIKE 'UPDATE analysis_session%'",
                        Integer.class) > 0);
                assertThat(messages).noneMatch(m -> m.getType() == AgentMessage.MessageType.SESSION_COMPLETE);
                assertThat(runtime.getStatus()).isEqualTo(AnalysisSession.SessionStatus.RUNNING);
            } finally {
                blocker.commit();
            }
            running.get();
        }
        assertThat(persistedAtEvent).containsExactly("COMPLETED:技术正文");
        assertThat(runtime.getSubscribers()).isEmpty();
        verifyNoInteractions(verdicts);
        assertThat(sessions.markCompleted(context)).isFalse();
        assertThat(sessions.markFailed(context, "迟到失败")).isFalse();
        assertThat(jdbc.queryForObject("SELECT session_status FROM analysis_session", String.class)).isEqualTo("COMPLETED");
    }

    @Test
    void expiryUsesClockBoundaryMergesMetadataAndHonorsBatchLimit() {
        sessions.createSession(context("expired-a"));
        sessions.createSession(context("expired-b"));
        sessions.createSession(context("recent"));
        jdbc.update("UPDATE analysis_session SET created_at=?, outputs=?::jsonb WHERE id LIKE 'expired-%'",
                LocalDateTime.ofInstant(NOW.minusSeconds(60), ZoneOffset.UTC), "{\"traceId\":\"keep-me\"}");
        ReflectionTestUtils.setField(sessions, "cleanupBatchSize", 1);

        assertThat(sessions.expireCreatedSessions()).containsExactly("expired-a");
        assertThat(sessions.expireCreatedSessions()).containsExactly("expired-b");
        assertThat(sessions.expireCreatedSessions()).isEmpty();
        assertThat(sessions.markRunning("expired-a")).isFalse();
        assertThat(sessions.markRunning("recent")).isTrue();
        var expired = sessions.getBySessionIdAndUser("expired-a", 42L);
        assertThat(expired.getOutputs()).containsEntry("traceId", "keep-me")
                .containsEntry("failureCode", "START_TIMEOUT");
        assertThat(expired.getCompletedAt()).isEqualTo(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        assertThat(sessions.getBySessionIdAndUser("expired-a", 99L)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "FAILED", "CANCELLED"})
    void terminalRecordsRejectStartExpiryAndLateWrites(String status) {
        var context = context("terminal");
        sessions.createSession(context);
        jdbc.update("UPDATE analysis_session SET session_status=?, created_at=?", status,
                LocalDateTime.ofInstant(NOW.minusSeconds(120), ZoneOffset.UTC));
        assertThat(sessions.markRunning("terminal")).isFalse();
        assertThat(sessions.expireCreatedSessions()).isEmpty();
        assertThat(sessions.markCompleted(context)).isFalse();
        assertThat(sessions.markFailed(context, "迟到")).isFalse();
        assertThat(sessions.getBySessionIdAndUser("terminal", 42L).getSessionStatus()).isEqualTo(status);
    }

    @Test
    void competingStartersOnlyClaimOnce() throws Exception {
        sessions.createSession(context("start-race"));
        var start = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> { start.await(); return sessions.markRunning("start-race"); });
            var second = workers.submit(() -> { start.await(); return sessions.markRunning("start-race"); });
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(true, false);
        }
    }

    @Test
    void concurrentStartAndExpiryCannotBothOwnCreatedRow() throws Exception {
        sessions.createSession(context("expiry-race"));
        var start = new CountDownLatch(1);
        // 模拟清理节点的时钟已经越过截止线，而启动节点仍在截止线前。
        LocalDateTime cleanupNow = LocalDateTime.ofInstant(NOW.plusSeconds(61), ZoneOffset.UTC);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var claim = workers.submit(() -> { start.await(); return sessions.markRunning("expiry-race"); });
            var expire = workers.submit(() -> {
                start.await();
                return mapper.expireCreatedSessions(cleanupNow.minusSeconds(60), cleanupNow, 200);
            });
            start.countDown();
            boolean claimed = claim.get();
            var expired = expire.get();
            assertThat((claimed ? 1 : 0) + expired.size()).isEqualTo(1);
            assertThat(sessions.getBySessionIdAndUser("expiry-race", 42L).getSessionStatus())
                    .isEqualTo(claimed ? "RUNNING" : "FAILED");
        }
    }

    @Test
    void failedSessionPersistsInterruptedRoleAsFailedWithPartialBody() {
        var context = context("partial-failure");
        String partial = "第一段正文\n\n> 本次输出已中断，以上内容未形成完整结论。";
        var output = AgentOutput.failure(AgentRole.TECHNICAL_ANALYST, "stream interrupted");
        output.setFullOutput(partial);
        context.addAgentOutput(AgentRole.TECHNICAL_ANALYST, output);
        sessions.createSession(context);
        assertThat(sessions.markRunning(context.getSessionId())).isTrue();
        assertThat(sessions.markFailed(context, "role failed")).isTrue();
        assertThat(jdbc.queryForObject("SELECT outputs->'agentOutputs'->'TECHNICAL_ANALYST'->>'fullOutput' "
                + "FROM analysis_session WHERE id='partial-failure'", String.class)).isEqualTo(partial);
        assertThat(jdbc.queryForObject("SELECT outputs->'agentOutputs'->'TECHNICAL_ANALYST'->>'status' "
                + "FROM analysis_session WHERE id='partial-failure'", String.class)).isEqualTo("FAILED");
        assertThat(sessions.getBySessionIdAndUser(context.getSessionId(), 42L).getSessionStatus()).isEqualTo("FAILED");
    }

    @Test
    void cleanupNeverExpiresRunningSession() {
        sessions.createSession(context("claimed"));
        assertThat(sessions.markRunning("claimed")).isTrue();
        jdbc.update("UPDATE analysis_session SET created_at=?",
                LocalDateTime.ofInstant(NOW.minusSeconds(120), ZoneOffset.UTC));
        assertThat(sessions.expireCreatedSessions()).isEmpty();
        assertThat(sessions.getBySessionIdAndUser("claimed", 42L).getSessionStatus()).isEqualTo("RUNNING");
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @MapperScan({"com.agentinvest.analysis.mapper", "com.agentinvest.analysis.verification.mapper"})
    @Import(AnalysisSessionService.class)
    static class TestApplication {
        @Bean Clock clock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
    }
}
