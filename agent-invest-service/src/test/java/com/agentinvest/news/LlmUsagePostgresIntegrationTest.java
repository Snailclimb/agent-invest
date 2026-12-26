package com.agentinvest.news;

import com.agentinvest.agent.core.port.LlmUsageRecorderPort.RequestInvocationRecordCommand;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import com.agentinvest.agent.infrastructure.llm.LlmUsageLogService;
import com.agentinvest.agent.infrastructure.persistence.mapper.LlmUsageLogMapper;
import com.agentinvest.agent.infrastructure.persistence.entity.LlmUsageLogEntity;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(classes = LlmUsagePostgresIntegrationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class LlmUsagePostgresIntegrationTest {

    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withEnv("POSTGRES_USER", "agentinvest").withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "usage_test").withExposedPorts(5432);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost()
                + ":" + POSTGRES.getMappedPort(5432) + "/usage_test");
        registry.add("spring.datasource.username", () -> "agentinvest");
        registry.add("spring.datasource.password", () -> "test-only");
    }

    @Autowired private LlmUsageLogService service;
    @Autowired private LlmUsageLogMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void schema() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("agent-invest-web"))) root = root.getParent();
        Path migrations = root.resolve("agent-invest-web/src/main/resources/db/migration");
        String baseline = Files.readString(migrations.resolve("V1__init_schema.sql"));
        int start = baseline.indexOf("CREATE TABLE IF NOT EXISTS llm_usage_log (");
        jdbc.execute("DROP TABLE IF EXISTS llm_usage_log");
        jdbc.execute(baseline.substring(start, baseline.indexOf(");", start) + 2));
        new ResourceDatabasePopulator(new FileSystemResource(migrations.resolve("V15__llm_usage_columns_converge.sql")))
                .execute(jdbc.getDataSource());
        jdbc.update("INSERT INTO llm_usage_log(user_id, status, input_tokens, output_tokens, cost_estimate) VALUES (7, 'COMPLETED', 1, 2, 0.01)");
        new ResourceDatabasePopulator(new FileSystemResource(migrations.resolve("V29__llm_usage_request_correlation.sql")))
                .execute(jdbc.getDataSource());
        new ResourceDatabasePopulator(new FileSystemResource(migrations.resolve("V30__llm_model_call_uniqueness.sql")))
                .execute(jdbc.getDataSource());
        new ResourceDatabasePopulator(new FileSystemResource(migrations.resolve("V32__llm_usage_token_breakdowns.sql")))
                .execute(jdbc.getDataSource());
    }

    @Test
    void stockLogicalCallsKeepCorrelationAndUnknownRetryCostWithoutRoleDoubleCounting() {
        var kind = com.agentinvest.agent.core.port.LlmUsageRecorderPort.InvocationKind.STOCK_ANALYSIS;
        service.recordModelInvocation(modelCommand("model-1", kind, 1, 0));
        service.recordModelInvocation(modelCommand("model-2", kind, 2, 1));
        var row = mapper.selectById(2);
        assertThat(row.getRecordScope()).isEqualTo("MODEL_CALL");
        assertThat(row.getSessionId()).isEqualTo("stock-session");
        assertThat(row.getCallId()).isEqualTo("model-1");
        assertDetailedUsage(row);
        assertNoBreakdown(mapper.selectById(3));
        assertThat(mapper.selectById(3).getAttemptCount()).isEqualTo(2);
        assertThat(mapper.selectById(3).getCostEstimate()).isNull();
        var summary = service.getQualitySummaries(null, null).stream()
                .filter(item -> "openai".equals(item.providerId())).findFirst().orElseThrow();
        assertThat(summary.callCount()).isEqualTo(2);
        assertThat(summary.successCount()).isEqualTo(2);
        assertThat(summary.unknownCostCallCount()).isEqualTo(1);
        assertThat(summary.costEstimate()).isNull();
        assertThatThrownBy(() -> service.recordModelInvocation(modelCommand("model-1", kind, 1, 0)))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM llm_usage_log WHERE session_id='stock-session'", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void researchQueriesHaveTheirOwnKindAndCannotOmitLogicalCallIdentity() {
        service.recordModelInvocation(modelCommand("query-1",
                com.agentinvest.agent.core.port.LlmUsageRecorderPort.InvocationKind.RESEARCH_QUERY, 1, 0));
        assertThat(mapper.selectById(2).getRequestKind()).isEqualTo("RESEARCH_QUERY");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO llm_usage_log(user_id, record_scope, request_kind) VALUES (7, 'MODEL_CALL', 'RESEARCH_QUERY')"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand modelCommand(
            String id, com.agentinvest.agent.core.port.LlmUsageRecorderPort.InvocationKind kind, int attempts, int failures) {
        return new com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand(
                42L, "stock-session", com.agentinvest.agent.core.model.AgentRole.RESEARCHER, kind,
                id, attempts, failures, "openai", "fake", 20L, "COMPLETED", null, new TokenUsage(10, 20, 6, 2, 15, 3), false);
    }

    @Test
    void migrationKeepsLegacyUsageWithoutInventingItsGranularityOrAttempts() {
        var row = mapper.selectById(1);
        assertThat(row.getRecordScope()).isEqualTo("LEGACY_UNKNOWN");
        assertThat(row.getRequestKind()).isEqualTo("LEGACY");
        assertThat(row.getAttemptCount()).isNull();
        assertThat(row.getCallId()).isNull();
        assertThat(row.getInputTokens()).isEqualTo(1);
        assertThat(row.getOutputTokens()).isEqualTo(2);
        assertNoBreakdown(row);
        assertThat(row.getCostEstimate()).isEqualByComparingTo("0.01");
    }

    @Test
    void newsPersistsWithoutSessionAndAggregatesFailureAsUnknownInsteadOfZero() {
        service.recordRequestInvocation(command("call-1", "COMPLETED", 1, 0));
        service.recordRequestInvocation(command("call-2", "FAILED", 3, 3));
        var saved = mapper.selectById(2);
        assertThat(saved.getSessionId()).isNull();
        assertThat(saved.getUserId()).isEqualTo(42);
        assertThat(saved.getRequestId()).isEqualTo("request-call-1");
        assertThat(saved.getRecordScope()).isEqualTo("REQUEST_CALL");
        assertThat(saved.getAttemptCount()).isEqualTo(1);
        assertDetailedUsage(saved);
        assertNoBreakdown(mapper.selectById(3));
        assertThat(mapper.selectById(3).getCostEstimate()).isNull();
        var summary = service.getQualitySummaries(null, null).stream()
                .filter(row -> "openai".equals(row.providerId())).findFirst().orElseThrow();
        assertThat(summary.callCount()).isEqualTo(2);
        assertThat(summary.successCount()).isEqualTo(1);
        assertThat(summary.failureCount()).isEqualTo(1);
        assertThat(summary.providerUsageCallCount()).isEqualTo(1);
        assertThat(summary.estimatedCallCount()).isZero();
        assertThat(summary.unknownUsageCallCount()).isEqualTo(1);
        assertThat(summary.unknownCostCallCount()).isEqualTo(1);
        assertThat(summary.usageMethod()).isEqualTo("UNKNOWN_INCOMPLETE");
        assertThat(summary.costEstimate()).isNull();
    }

    @Test
    void repeatedLogicalCallCannotDoubleCountCost() {
        var command = command("same-call", "COMPLETED", 1, 0);
        service.recordRequestInvocation(command);
        assertThatThrownBy(() -> service.recordRequestInvocation(command))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM llm_usage_log WHERE call_id='same-call'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void migrationRejectsImpossibleAttemptCounts() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO llm_usage_log(user_id, attempt_count, failed_attempt_count) VALUES (7, 1, 2)"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "cached_tokens = -1", "cached_tokens = 2",
            "cache_creation_tokens = -1", "cache_creation_tokens = 2",
            "reasoning_tokens = -1", "reasoning_tokens = 3",
            "tool_use_prompt_tokens = -1", "tool_use_prompt_tokens = 2",
            "cached_tokens = 0, input_tokens = NULL",
            "cache_creation_tokens = 0, input_tokens = NULL",
            "reasoning_tokens = 0, output_tokens = NULL",
            "tool_use_prompt_tokens = 0, input_tokens = NULL"
    })
    void migrationRejectsBreakdownsOutsideTheirParentTotal(String assignments) {
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_log SET " + assignments + " WHERE id = 1"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void migrationAllowsZeroAndOverlappingSubsetsAtParentBoundaries() {
        jdbc.update("""
                UPDATE llm_usage_log SET cached_tokens = 0, cache_creation_tokens = 1,
                    reasoning_tokens = 2, tool_use_prompt_tokens = 1 WHERE id = 1
                """);
        var row = mapper.selectById(1);
        assertThat(row.getCachedTokens()).isZero();
        assertThat(row.getCacheCreationTokens()).isEqualTo(1);
        assertThat(row.getReasoningTokens()).isEqualTo(2);
        assertThat(row.getToolUsePromptTokens()).isEqualTo(1);
        assertThat(row.getInputTokens()).isEqualTo(1);
        assertThat(row.getOutputTokens()).isEqualTo(2);
    }

    private void assertDetailedUsage(LlmUsageLogEntity row) {
        assertThat(row.getInputTokens()).isEqualTo(10);
        assertThat(row.getOutputTokens()).isEqualTo(20);
        assertThat(row.getCachedTokens()).isEqualTo(6);
        assertThat(row.getCacheCreationTokens()).isEqualTo(2);
        assertThat(row.getReasoningTokens()).isEqualTo(15);
        assertThat(row.getToolUsePromptTokens()).isEqualTo(3);
    }

    private void assertNoBreakdown(LlmUsageLogEntity row) {
        assertThat(row.getCachedTokens()).isNull();
        assertThat(row.getCacheCreationTokens()).isNull();
        assertThat(row.getReasoningTokens()).isNull();
        assertThat(row.getToolUsePromptTokens()).isNull();
    }

    private RequestInvocationRecordCommand command(String id, String status, int attempts, int failures) {
        return new RequestInvocationRecordCommand(42L, "request-" + id, id, attempts, failures,
                "openai", "fake", "input", "output", 10L, status, null, new TokenUsage(10, 20, 6, 2, 15, 3), false);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = LlmUsageLogMapper.class)
    @Import({com.agentinvest.agent.infrastructure.llm.ModelRoutingMetadata.class, LlmUsageLogService.class, com.agentinvest.common.monitor.RuntimeObservations.class})
    static class TestApplication {
        @org.springframework.context.annotation.Bean
        io.micrometer.core.instrument.MeterRegistry monitorMeters() {
            return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        }
    }
}
