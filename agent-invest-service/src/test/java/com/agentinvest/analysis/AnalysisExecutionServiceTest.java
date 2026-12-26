package com.agentinvest.analysis;

import com.agentinvest.agent.application.*;
import com.agentinvest.agent.core.agent.BaseAgent;
import com.agentinvest.agent.core.model.*;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.infrastructure.agentscope.SupplementalAgentProperties;
import com.agentinvest.agent.infrastructure.agentscope.SupplementalAgentRunner;
import com.agentinvest.agent.infrastructure.agentscope.react.AgentScopePipelineExecutionStrategy;
import com.agentinvest.mcp.McpToolResolver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AnalysisExecutionServiceTest {

    private final AnalysisSessionDomainService persistence = mock(AnalysisSessionDomainService.class);
    private final MemoryStorePort memory = mock(MemoryStorePort.class);
    private final ExecutionEventPublisher events = new ExecutionEventPublisher();
    private final McpToolResolver mcp = mock(McpToolResolver.class);
    private final AnalysisTaskExecutor executor = mock(AnalysisTaskExecutor.class);
    private final AgentFactory agents = mock(AgentFactory.class);
    private final List<AgentMessage> messages = new ArrayList<>();
    private final Runnable closeStream = mock(Runnable.class);
    private AgentOrchestrator engine;
    private final com.agentinvest.common.monitor.RuntimeObservations observations =
            new com.agentinvest.common.monitor.RuntimeObservations(new SimpleMeterRegistry(), 15, 20);
    private final SimpleMeterRegistry stageMetrics = new SimpleMeterRegistry();
    private final AnalysisBudgetProperties budgetProperties = new AnalysisBudgetProperties();

    private AnalysisExecutionService service() {
        var skills = mock(SkillKnowledgePort.class);
        when(skills.loadSkillKnowledgeForStrategy(any())).thenReturn(SkillKnowledgePort.SkillLoadResult.empty());
        var pipeline = new AgentScopePipelineExecutionStrategy(agents, events,
                new SupplementalAgentRunner(new SupplementalAgentProperties(), events, new SimpleMeterRegistry()));
        engine = new AgentOrchestrator(new ExecutionStrategyRegistry(List.of(pipeline)), events, memory, skills);
        when(persistence.markRunning(any())).thenReturn(true);
        when(persistence.markCompleted(any())).thenReturn(true);
        when(persistence.markFailed(any(), any())).thenReturn(true);
        doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
                .when(executor).submit(any(), any(), any(), any());
        var service = new AnalysisExecutionService(engine, persistence, events, memory, mcp, executor,
                budgetProperties, stageMetrics);
        service.setObservations(observations);
        return service;
    }

    @Test
    void stageMetricsCoverQueueCommitAndPostprocessingWithoutSummingParallelRoles() {
        var service = service();
        output(AgentRole.TECHNICAL_ANALYST, AgentOutput.success(AgentRole.TECHNICAL_ANALYST, "正文", "摘要"));
        service.submit(session(List.of("TECHNICAL_ANALYST")), messages::add, closeStream);
        for (String stage : List.of("queue", "configuration", "skills", "memory_recall", "strategy",
                "phase.PARALLEL_ANALYSIS_RUNNING", "persist_completed", "terminal_event", "postprocessing")) {
            assertThat(stageMetrics.get("agentinvest.analysis.stage.duration").tag("stage", stage).timer().count()).isEqualTo(1);
        }
        assertThat(stageMetrics.get("agentinvest.analysis.wall.duration").tag("outcome", "completed").timer().count()).isEqualTo(1);
    }

    @Test
    void sharedBudgetFailureKeepsCompletedSiblingAndSkipsLaterStagesEvenWithoutSubscriber() {
        budgetProperties.setMaxModelCalls(1);
        var service = service();
        var researcher = mock(BaseAgent.class);
        var analyst = mock(BaseAgent.class);
        when(agents.getAgent(AgentRole.RESEARCHER)).thenReturn(researcher);
        when(agents.getAgent(AgentRole.TECHNICAL_ANALYST)).thenReturn(analyst);
        when(researcher.analyze(any(), any())).thenAnswer(inv -> {
            AnalysisContext context = inv.getArgument(0);
            context.getExecutionBudget().reserveModelCall();
            return AgentOutput.success(AgentRole.RESEARCHER, "已完成的研究正文", "摘要");
        });
        when(analyst.analyze(any(), any())).thenAnswer(inv -> {
            AnalysisContext context = inv.getArgument(0);
            context.getExecutionBudget().reserveModelCall();
            throw new AssertionError("must not reach model");
        });
        var session = session(List.of("RESEARCHER", "TECHNICAL_ANALYST"));
        service.submit(session, ignored -> { throw new IllegalStateException("client disconnected"); }, closeStream);
        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.FAILED);
        assertThat(session.getContext().getFailureCode()).isEqualTo("ANALYSIS_MODEL_BUDGET_EXHAUSTED");
        assertThat(session.getContext().getExecutionBudget().snapshot().finished()).isTrue();
        assertThat(session.getContext().getAgentOutputs().get(AgentRole.RESEARCHER).getFullOutput())
                .isEqualTo("已完成的研究正文");
        verify(persistence, never()).markCompleted(any());
        verify(persistence).markFailed(any(), contains("模型调用预算"));
        verify(memory, never()).persistContext(any());
        verify(agents, never()).getAgent(AgentRole.PORTFOLIO_MANAGER);
        verify(closeStream).run();
        assertThat(session.getSubscribers()).isEmpty();
    }

    private void output(AgentRole role, AgentOutput output) {
        var agent = mock(BaseAgent.class);
        when(agents.getAgent(role)).thenReturn(agent);
        when(agent.analyze(any(), any())).thenReturn(output);
    }

    private AnalysisSession session(List<String> roles) {
        return new AnalysisSession(AnalysisContext.builder().sessionId("contract-test")
                .userId(42L).stockCode("600000").targetRoles(roles).build());
    }

    @ParameterizedTest
    @EnumSource(value = AgentRole.class, names = {"RESEARCHER", "TECHNICAL_ANALYST", "SENTIMENT_ANALYST"})
    void realPipelineCompletesEachRequestedAnalystWithoutInventingDecision(AgentRole role) {
        var service = service();
        output(role, AgentOutput.success(role, "角色正文", "角色摘要"));
        var session = session(List.of(role.getCode()));
        service.submit(session, messages::add, closeStream);

        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.COMPLETED);
        assertThat(session.getContext().getAgentOutputs()).containsOnlyKeys(role);
        verify(persistence).markCompleted(session.getContext());
        verify(memory, never()).persistContext(any());
        assertThat(messages).anyMatch(m -> m.getType() == AgentMessage.MessageType.SESSION_COMPLETE);
        assertThat(session.getSubscribers()).isEmpty();
        verify(closeStream).run();
        verify(mcp).clearSessionCache(session.getSessionId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"failed", "blank", "missing"})
    void unsuccessfulRequestedRoleKeepsSiblingAndFailsSession(String outcome) {
        var service = service();
        output(AgentRole.RESEARCHER, AgentOutput.success(AgentRole.RESEARCHER, "保留正文", "摘要"));
        output(AgentRole.TECHNICAL_ANALYST, switch (outcome) {
            case "blank" -> AgentOutput.success(AgentRole.TECHNICAL_ANALYST, " ", "摘要");
            case "missing" -> null;
            default -> AgentOutput.failure(AgentRole.TECHNICAL_ANALYST, "故障");
        });
        var session = session(List.of("RESEARCHER", "TECHNICAL_ANALYST"));
        service.submit(session, messages::add, closeStream);

        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.FAILED);
        assertThat(session.getContext().getAgentOutputs().get(AgentRole.RESEARCHER).getFullOutput()).isEqualTo("保留正文");
        verify(persistence, never()).markCompleted(any());
        assertThat(messages).noneMatch(m -> m.getType() == AgentMessage.MessageType.SESSION_COMPLETE);
        assertTerminalTimings("failed");
    }

    private void assertTerminalTimings(String outcome) {
        for (String stage : List.of("queue", "persist_failed", "terminal_event", "postprocessing")) {
            assertThat(stageMetrics.get("agentinvest.analysis.stage.duration").tag("stage", stage).timer().count()).isEqualTo(1);
        }
        var wall = stageMetrics.get("agentinvest.analysis.wall.duration").tag("outcome", outcome).timer();
        assertThat(wall.count()).isEqualTo(1);
        assertThat(wall.totalTime(java.util.concurrent.TimeUnit.NANOSECONDS)).isGreaterThanOrEqualTo(
                stageMetrics.get("agentinvest.analysis.stage.duration").tag("stage", "postprocessing")
                        .timer().totalTime(java.util.concurrent.TimeUnit.NANOSECONDS));
    }

    @Test
    void managerExpandsDependenciesButPreservesRequestAndAllowsSupplementalDegradation() {
        var service = service();
        for (var role : List.of(AgentRole.RESEARCHER, AgentRole.SENTIMENT_ANALYST, AgentRole.PORTFOLIO_MANAGER)) {
            output(role, AgentOutput.success(role, "正文", "摘要"));
        }
        output(AgentRole.TECHNICAL_ANALYST, AgentOutput.failure(AgentRole.TECHNICAL_ANALYST, "超时"));
        var session = session(List.of("PORTFOLIO_MANAGER"));
        service.submit(session, messages::add, closeStream);

        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.COMPLETED);
        assertThat(session.getContext().getTargetRoles()).containsExactly("PORTFOLIO_MANAGER");
        assertThat(session.getContext().getAgentOutputs()).hasSize(4);
    }

    @Test
    void commitFailureNeverSendsCompleteEvenWhenFailurePersistenceAlsoFails() {
        var service = service();
        output(AgentRole.RESEARCHER, AgentOutput.success(AgentRole.RESEARCHER, "正文", "摘要"));
        when(persistence.markCompleted(any())).thenThrow(new IllegalStateException("数据库不可用"));
        when(persistence.markFailed(any(), any())).thenThrow(new IllegalStateException("仍不可用"));
        var session = session(List.of("RESEARCHER"));
        service.submit(session, messages::add, closeStream);

        assertThat(messages).noneMatch(m -> m.getType() == AgentMessage.MessageType.SESSION_COMPLETE);
        assertThat(session.getStatus()).isNotEqualTo(AnalysisSession.SessionStatus.COMPLETED);
        verify(persistence, never()).afterCompleted(any());
        verify(persistence, never()).afterFailed(any(), any());
        var monitored = observations.snapshot().stream().filter(item -> item.id().equals("ANALYSIS")).findFirst().orElseThrow();
        assertThat(monitored.counts().get(com.agentinvest.common.monitor.RuntimeObservations.Outcome.FAILED)).isEqualTo(1L);
        assertThat(monitored.active()).isZero();
        assertThat(session.getSubscribers()).isEmpty();
    }

    @Test
    void lostTerminalUpdateDoesNotAnnounceSuccessOrInventPersistedFailure() {
        var service = service();
        output(AgentRole.RESEARCHER, AgentOutput.success(AgentRole.RESEARCHER, "正文", "摘要"));
        when(persistence.markCompleted(any())).thenReturn(false);
        when(persistence.markFailed(any(), any())).thenReturn(false);
        var session = engine.createSession(session(List.of("RESEARCHER")).getContext());

        service.submit(session, messages::add, closeStream);

        assertThat(messages).noneMatch(m -> m.getType() == AgentMessage.MessageType.SESSION_COMPLETE);
        assertThat(messages).filteredOn(m -> m.getType() == AgentMessage.MessageType.AGENT_ERROR
                && m.getRole() == null).singleElement()
                .satisfies(message -> assertThat(message.getContent()).contains("未确认失败状态已保存"));
        // 数据库未确认终态，不把本机对象标为持久化 FAILED；释放对象后由查询接口回读数据库。
        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.RUNNING);
        assertThat(engine.getSession(session.getSessionId())).isNull();
        var order = inOrder(persistence);
        order.verify(persistence).markCompleted(session.getContext());
        order.verify(persistence).markFailed(any(), any());
        verify(persistence, never()).afterCompleted(any());
        verify(persistence, never()).afterFailed(any(), any());
        verify(memory, never()).persistContext(any());
        assertThat(session.getSubscribers()).isEmpty();
        verify(closeStream).run();
        verify(mcp).clearSessionCache(session.getSessionId());
    }

    @Test
    void completionSideEffectsAndDisconnectedClientNeverReverseCommittedSuccess() {
        var service = service();
        for (var role : List.of(AgentRole.RESEARCHER, AgentRole.SENTIMENT_ANALYST, AgentRole.TECHNICAL_ANALYST,
                AgentRole.PORTFOLIO_MANAGER)) {
            output(role, AgentOutput.success(role, "正文", "摘要"));
        }
        doThrow(new IllegalStateException("通知不可用")).when(persistence).afterCompleted(any());

        var session = session(List.of());
        service.submit(session, ignored -> { throw new IllegalStateException("连接关闭"); }, closeStream);

        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.COMPLETED);
        verify(persistence, never()).markFailed(any(), any());
        assertThat(session.getSubscribers()).isEmpty();
        verify(memory, never()).persistContext(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void memoryWaitsForQualityAdmissionAndFailureCannotReverseCompletion(boolean admitted) {
        var service = service();
        for (var role : List.of(AgentRole.RESEARCHER, AgentRole.SENTIMENT_ANALYST,
                AgentRole.TECHNICAL_ANALYST, AgentRole.PORTFOLIO_MANAGER)) {
            output(role, AgentOutput.success(role, "完整原文", "观点"));
        }
        when(persistence.afterCompleted(any())).thenReturn(admitted);
        if (admitted) doThrow(new IllegalStateException("记忆故障")).when(memory).persistContext(any());
        var session = session(List.of());
        service.submit(session, messages::add, closeStream);
        var order = inOrder(persistence, memory);
        order.verify(persistence).markCompleted(session.getContext());
        order.verify(persistence).afterCompleted(session.getContext());
        if (admitted) order.verify(memory).persistContext(session.getContext());
        else verify(memory, never()).persistContext(any());
        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.COMPLETED);
        assertThat(session.getContext().getAgentOutputs().get(AgentRole.PORTFOLIO_MANAGER).getFullOutput())
                .isEqualTo("完整原文");
        verify(persistence, never()).markFailed(any(), any());
    }

    @Test
    void executorRejectionFailsClaimedSessionAndCleansSubscription() {
        var service = service();
        doAnswer(inv -> {
            Consumer<AnalysisCapacityException> rejected = inv.getArgument(2);
            rejected.accept(new AnalysisCapacityException(
                    AnalysisCapacityException.Reason.ANALYSIS_EXECUTOR_STOPPED));
            return null;
        }).when(executor).submit(any(), any(), any(), any());
        var session = session(List.of("RESEARCHER"));
        service.submit(session, messages::add, closeStream);

        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.FAILED);
        assertThat(session.getContext().getFailureCode()).isEqualTo("ANALYSIS_EXECUTOR_STOPPED");
        verifyNoInteractions(agents);
        assertTerminalTimings("rejected");
        verify(persistence).markFailed(any(), any());
        assertThat(session.getSubscribers()).isEmpty();
        verify(closeStream).run();
    }

    @Test
    void lostClaimDoesNotExecuteOrSubscribe() {
        var service = service();
        when(persistence.markRunning(any())).thenReturn(false);
        var session = session(List.of("RESEARCHER"));
        assertThatThrownBy(() -> service.submit(session, messages::add, closeStream))
                .isInstanceOf(com.agentinvest.common.exception.BusinessException.class);
        verifyNoInteractions(executor, agents);
        assertThat(session.getSubscribers()).isEmpty();
    }

    @Test
    void resumeReplaysWithoutClaimingOrSubmittingAnotherAnalysis() {
        var service = service();
        var session = session(List.of("RESEARCHER"));
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "固定输出"));

        service.resume(session, 0, messages::add);
        service.resume(session, 1, ignored -> { });

        assertThat(messages).extracting(AgentMessage::getContent).containsExactly("固定输出");
        verify(persistence, never()).markRunning(any());
        verifyNoInteractions(executor, agents, closeStream);
    }
}
