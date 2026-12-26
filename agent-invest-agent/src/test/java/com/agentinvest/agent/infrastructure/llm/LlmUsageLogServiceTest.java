package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.LlmUsageQualitySummary;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.infrastructure.persistence.entity.LlmUsageLogEntity;
import com.agentinvest.agent.infrastructure.persistence.mapper.LlmUsageLogMapper.QualitySummaryRow;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmUsageLogServiceTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"COMPLETED,2,1", "FAILED,1,1", "CANCELLED,1,0", "FAILED,0,0"})
    void logicalCallCannotPresentLastResponseAsCompleteUsage(String status, int attempts, int failed) {
        var service = newService();
        service.recordModelInvocation(modelCall(status, attempts, failed, detailedUsage()));
        assertEquals("MODEL_CALL", service.saved.getRecordScope());
        assertEquals("session-model", service.saved.getSessionId());
        assertEquals(attempts, service.saved.getAttemptCount());
        assertEquals(failed, service.saved.getFailedAttemptCount());
        assertEquals("UNKNOWN_INCOMPLETE", service.saved.getUsageMethod());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getInputTokens());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getCostEstimate());
        assertNoBreakdown(service.saved);
    }

    @Test
    void concreteModelPricesOverrideLegacyProviderEstimate() {
        var service = newService();
        var metadata = new ModelRoutingMetadata();
        var entry = new ModelRoutingMetadata.Entry();
        entry.setInputPer1k(new BigDecimal("1"));
        entry.setOutputPer1k(new BigDecimal("3"));
        metadata.getModels().put("openai/fake", entry);
        ReflectionTestUtils.setField(service, "modelMetadata", metadata);
        service.recordModelInvocation(modelCall("COMPLETED", 1, 0, new LlmUsageRecorderPort.TokenUsage(1000, 1000)));
        assertEquals(new BigDecimal("4.0000"), service.saved.getCostEstimate());
    }

    @Test
    void successfulLogicalCallUsesProviderUsageAndMissingUsageRemainsUnknown() {
        var service = newService();
        service.recordModelInvocation(modelCall("COMPLETED", 1, 0, new LlmUsageRecorderPort.TokenUsage(10, 20)));
        assertEquals("PROVIDER_USAGE", service.saved.getUsageMethod());
        assertEquals(new BigDecimal("0.0500"), service.saved.getCostEstimate());
        assertNoBreakdown(service.saved);
        service.recordModelInvocation(modelCall("COMPLETED", 1, 0, null));
        assertEquals("UNKNOWN_INCOMPLETE", service.saved.getUsageMethod());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getCostEstimate());
        assertNoBreakdown(service.saved);
    }

    @Test
    void modelBreakdownsAreStoredAsSubsetsWithoutIncreasingTotalsOrCost() {
        var service = newService();
        service.recordModelInvocation(modelCall("COMPLETED", 1, 0, detailedUsage()));
        assertDetailedUsage(service.saved);
        assertEquals(new BigDecimal("0.0500"), service.saved.getCostEstimate());
    }

    @Test
    void invalidBreakdownsDoNotDiscardValidTotalsOrOtherDetails() {
        var service = newService();
        service.recordModelInvocation(modelCall("COMPLETED", 1, 0,
                new LlmUsageRecorderPort.TokenUsage(10, 20, -1, 11, 21, 3)));
        assertNull(service.saved.getCachedTokens());
        assertNull(service.saved.getCacheCreationTokens());
        assertNull(service.saved.getReasoningTokens());
        assertEquals(3, service.saved.getToolUsePromptTokens());
        assertEquals(10, service.saved.getInputTokens());
        assertEquals(20, service.saved.getOutputTokens());
        assertEquals(new BigDecimal("0.0500"), service.saved.getCostEstimate());
    }

    @Test
    void zeroBreakdownsAndParentTotalBoundariesAreValid() {
        var service = newService();
        service.recordModelInvocation(modelCall("COMPLETED", 1, 0,
                new LlmUsageRecorderPort.TokenUsage(10, 20, 0, 10, 20, 10)));
        assertEquals(0, service.saved.getCachedTokens());
        assertEquals(10, service.saved.getCacheCreationTokens());
        assertEquals(20, service.saved.getReasoningTokens());
        assertEquals(10, service.saved.getToolUsePromptTokens());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"COMPLETED", "EMPTY"})
    void completedRequestsKeepProviderDetailsEvenWhenTextIsEmpty(String status) {
        var service = newService();
        service.recordRequestInvocation(request(status, 1, 0, detailedUsage()));
        assertDetailedUsage(service.saved);
        assertEquals(new BigDecimal("0.0500"), service.saved.getCostEstimate());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"COMPLETED,2,1", "FAILED,1,1", "CANCELLED,1,0"})
    void incompleteRequestsDiscardLastSnapshotBreakdowns(String status, int attempts, int failed) {
        var service = newService();
        service.recordRequestInvocation(request(status, attempts, failed, detailedUsage()));
        assertEquals("UNKNOWN_INCOMPLETE", service.saved.getUsageMethod());
        assertNull(service.saved.getInputTokens());
        assertNull(service.saved.getOutputTokens());
        assertNull(service.saved.getCostEstimate());
        assertNoBreakdown(service.saved);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"FAILED", "CANCELLED"})
    void incompleteDirectInvocationsDiscardLastSnapshotBreakdowns(String status) {
        var service = newService();
        service.recordDirectInvocation(new LlmUsageRecorderPort.DirectInvocationRecordCommand(
                null, AgentRole.RESEARCHER, "openai", "fake", "input", "partial", 10L,
                status, null, detailedUsage(), false));
        assertEquals("UNKNOWN_INCOMPLETE", service.saved.getUsageMethod());
        assertNull(service.saved.getCostEstimate());
        assertNoBreakdown(service.saved);
    }

    @Test
    void modelUsageStorageFailureIsObservable() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(registry);
        var service = new LlmUsageLogService(provider) {
            @Override public boolean save(LlmUsageLogEntity entity) { throw new IllegalStateException("db down"); }
        };
        var observations = new com.agentinvest.common.monitor.RuntimeObservations(registry, 15, 20);
        service.setObservations(observations);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> service.recordModelInvocation(modelCall("CANCELLED", 1, 0, null)));
        assertEquals(1L, observations.snapshot().stream().filter(item -> item.id().equals("MODEL"))
                .findFirst().orElseThrow().counts().get(com.agentinvest.common.monitor.RuntimeObservations.Outcome.CANCELLED));
        assertEquals(1.0, registry.get("agentinvest.llm.usage_record_failures")
                .tag("request_kind", "STOCK_ANALYSIS").counter().count());
    }

    @Test
    void modelTelemetryDoesNotCountRoleSummariesAgain() {
        var service = newService();
        var observations = new com.agentinvest.common.monitor.RuntimeObservations(new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), 15, 20);
        service.setObservations(observations);
        service.recordModelInvocation(modelCall("COMPLETED", 2, 1, null));
        service.record(new LlmUsageRecorderPort.UsageRecordCommand(null, AgentRole.RESEARCHER, "openai", "fake",
                AgentOutput.success(AgentRole.RESEARCHER, "text", "summary"), 10L, "COMPLETED", null, false));
        var model = observations.snapshot().stream().filter(item -> item.id().equals("MODEL")).findFirst().orElseThrow();
        assertEquals(1L, model.counts().get(com.agentinvest.common.monitor.RuntimeObservations.Outcome.SUCCESS));
        assertEquals(1L, model.retries());
    }

    private LlmUsageRecorderPort.ModelInvocationRecordCommand modelCall(
            String status, int attempts, int failed, LlmUsageRecorderPort.TokenUsage usage) {
        return new LlmUsageRecorderPort.ModelInvocationRecordCommand(7L, "session-model", AgentRole.RESEARCHER,
                LlmUsageRecorderPort.InvocationKind.STOCK_ANALYSIS, "call-model", attempts, failed,
                "openai", "fake", 10L, status, null, usage, false);
    }

    @Test
    void failedAgentOutputHasUnknownUsageAndNoInventedZeroCost() {
        CapturingLlmUsageLogService service = newService();
        var output = AgentOutput.builder().status(AgentOutput.AgentStatus.FAILED).fullOutput("partial")
                .inputTokens(100).outputTokens(10).usageEstimated(false).build();
        service.record(new LlmUsageRecorderPort.UsageRecordCommand(null, AgentRole.RESEARCHER,
                "deepseek", "fake", output, 10L, "FAILED", "interrupted", false));
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getInputTokens());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getOutputTokens());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getCostEstimate());
        assertEquals("UNKNOWN_INCOMPLETE", service.saved.getUsageMethod());
    }

    @Test
    void recordDirectInvocation_marksFailedCallsAsIncompleteInsteadOfInventingUsage() {
        CapturingLlmUsageLogService service = newService();
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .sessionId("session-usage")
                .stockCode("sh600519")
                .stockName("贵州茅台")
                .build();

        service.recordDirectInvocation(new LlmUsageRecorderPort.DirectInvocationRecordCommand(
                context,
                AgentRole.RESEARCHER,
                "openai-main",
                "gpt-test",
                "0123456789",
                null,
                123L,
                "FAILED",
                "timeout",
                null,
                false));

        LlmUsageLogEntity saved = service.saved;
        assertNotNull(saved);
        assertEquals("FAILED", saved.getStatus());
        org.junit.jupiter.api.Assertions.assertNull(saved.getInputTokens());
        org.junit.jupiter.api.Assertions.assertNull(saved.getOutputTokens());
        assertEquals(123, saved.getDurationMs());
        org.junit.jupiter.api.Assertions.assertNull(saved.getCostEstimate());
        assertEquals(false, saved.getFallbackUsed());
        assertEquals(true, saved.getUsageEstimated());
        assertEquals("UNKNOWN_INCOMPLETE", saved.getUsageMethod());
    }

    @Test
    void record_usesProviderUsageWhenAgentOutputCarriesRealUsage() {
        CapturingLlmUsageLogService service = newService();
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .sessionId("session-provider-usage")
                .stockCode("sh600519")
                .stockName("贵州茅台")
                .build();
        AgentOutput output = AgentOutput.success(AgentRole.PORTFOLIO_MANAGER, "最终观点", "看多");
        output.setInputTokens(123);
        output.setOutputTokens(45);
        output.setUsageEstimated(false);
        output.setUsageMethod(LlmUsageRecorderPort.USAGE_METHOD_PROVIDER);
        output.setDurationMs(88L);

        service.record(new LlmUsageRecorderPort.UsageRecordCommand(
                context,
                AgentRole.PORTFOLIO_MANAGER,
                "openai-main",
                "gpt-test",
                output,
                output.getDurationMs(),
                output.getStatus().name(),
                null,
                false));

        LlmUsageLogEntity saved = service.saved;
        assertNotNull(saved);
        assertEquals(123, saved.getInputTokens());
        assertEquals(45, saved.getOutputTokens());
        assertFalse(saved.getUsageEstimated());
        assertEquals(LlmUsageRecorderPort.USAGE_METHOD_PROVIDER, saved.getUsageMethod());
    }

    @Test
    void recordDirectInvocation_usesProviderUsageWhenAvailable() {
        CapturingLlmUsageLogService service = newService();
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .sessionId("session-direct-provider-usage")
                .stockCode("sh600519")
                .stockName("贵州茅台")
                .build();

        service.recordDirectInvocation(new LlmUsageRecorderPort.DirectInvocationRecordCommand(
                context,
                AgentRole.DEBATER_1,
                "openai-main",
                "gpt-test",
                "input text that would otherwise be estimated",
                "output text",
                42L,
                "COMPLETED",
                null,
                detailedUsage(),
                false));

        LlmUsageLogEntity saved = service.saved;
        assertNotNull(saved);
        assertEquals(10, saved.getInputTokens());
        assertEquals(20, saved.getOutputTokens());
        assertFalse(saved.getUsageEstimated());
        assertEquals(LlmUsageRecorderPort.USAGE_METHOD_PROVIDER, saved.getUsageMethod());
        assertDetailedUsage(saved);
    }

    @Test
    void getQualitySummaries_groupsCallsByProviderModelAndRole() {
        CapturingLlmUsageLogService service = newService();
        service.rows = List.of(
                summaryRow("openai", "gpt-test", "RESEARCHER", 2, 1, 1, 1,
                        "2000.00", 140, 50, "0.3400", 2, 0));

        List<LlmUsageQualitySummary> summaries =
                service.getQualitySummaries(LocalDateTime.now().minusDays(7), null);

        assertEquals(1, summaries.size());
        LlmUsageQualitySummary summary = summaries.getFirst();
        assertEquals("openai", summary.providerId());
        assertEquals("gpt-test", summary.modelName());
        assertEquals("RESEARCHER", summary.agentRole());
        assertEquals(2, summary.callCount());
        assertEquals(1, summary.successCount());
        assertEquals(1, summary.failureCount());
        assertEquals(1, summary.fallbackCount());
        assertEquals(new BigDecimal("0.5000"), summary.successRate());
        assertEquals(new BigDecimal("2000.00"), summary.avgDurationMs());
        assertEquals(140, summary.inputTokens());
        assertEquals(50, summary.outputTokens());
        assertEquals(new BigDecimal("0.3400"), summary.costEstimate());
        assertEquals(2, summary.estimatedCallCount());
        assertEquals(0, summary.providerUsageCallCount());
        assertTrue(summary.usageEstimated());
        assertEquals(LlmUsageRecorderPort.USAGE_METHOD_CHAR_ESTIMATE, summary.usageMethod());
    }

    @Test
    void getQualitySummaries_marksMixedUsageWhenSomeRowsAreEstimated() {
        CapturingLlmUsageLogService service = newService();
        service.rows = List.of(
                summaryRow("openai", "gpt-test", "RESEARCHER", 3, 3, 0, 0,
                        "1000.00", 300, 90, "0.4800", 1, 2));

        LlmUsageQualitySummary summary =
                service.getQualitySummaries(LocalDateTime.now().minusDays(7), null).getFirst();

        assertEquals(1, summary.estimatedCallCount());
        assertEquals(2, summary.providerUsageCallCount());
        assertTrue(summary.usageEstimated());
        assertEquals(LlmUsageRecorderPort.USAGE_METHOD_MIXED, summary.usageMethod());
    }

    @Test
    void requestUsageHasExplicitScopeAndNeverFakesAnalysisSession() {
        var service = newService();
        service.recordRequestInvocation(request("COMPLETED", 1, 0, new LlmUsageRecorderPort.TokenUsage(10, 20)));
        var row = service.saved;
        assertEquals(7L, row.getUserId());
        assertEquals("request-1", row.getRequestId());
        assertEquals("call-1", row.getCallId());
        assertEquals("MARKET_NEWS", row.getRequestKind());
        assertEquals("REQUEST_CALL", row.getRecordScope());
        org.junit.jupiter.api.Assertions.assertNull(row.getSessionId());
        assertEquals(1, row.getAttemptCount());
        assertEquals(0, row.getFailedAttemptCount());
        assertFalse(row.getUsageEstimated());
        assertEquals(new BigDecimal("0.0500"), row.getCostEstimate());
    }

    @Test
    void recoveredCallCannotTreatLastAttemptUsageAsWholeCallCost() {
        var service = newService();
        service.recordRequestInvocation(request("COMPLETED", 2, 1, new LlmUsageRecorderPort.TokenUsage(10, 20)));
        assertEquals("COMPLETED", service.saved.getStatus());
        assertEquals("UNKNOWN_INCOMPLETE", service.saved.getUsageMethod());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getInputTokens());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getCostEstimate());
        assertNoBreakdown(service.saved);
    }

    @Test
    void failedRequestCannotBeEstimatedFromPartialOutput() {
        var service = newService();
        service.recordRequestInvocation(request("FAILED", 1, 1, null));
        assertEquals("UNKNOWN_INCOMPLETE", service.saved.getUsageMethod());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getCostEstimate());
        assertNoBreakdown(service.saved);
    }

    @Test
    void partialUsageUsesLabeledEstimateInsteadOfFillingMissingHalfWithZero() {
        var service = newService();
        service.recordRequestInvocation(request("COMPLETED", 1, 0, new LlmUsageRecorderPort.TokenUsage(10, null, 6, 2, 15, 3)));
        assertTrue(service.saved.getUsageEstimated());
        assertEquals("CHAR_COUNT_ESTIMATE", service.saved.getUsageMethod());
        assertEquals(3, service.saved.getOutputTokens());
        assertNoBreakdown(service.saved);
    }

    @Test
    void unknownPriceIsNotZeroEvenIfProviderReturnedUsage() {
        var service = newService();
        service.recordDirectInvocation(new LlmUsageRecorderPort.DirectInvocationRecordCommand(
                null, AgentRole.RESEARCHER, "unpriced", "model", "input", "output", 10L,
                "COMPLETED", null, new LlmUsageRecorderPort.TokenUsage(10, 20), false));
        assertFalse(service.saved.getUsageEstimated());
        org.junit.jupiter.api.Assertions.assertNull(service.saved.getCostEstimate());
    }

    @Test
    void aggregateWithUnknownCostDoesNotPresentKnownSubtotalAsCompleteTotal() {
        var service = newService();
        var row = summaryRow("openai", "model", "researcher", 2, 1, 1, 0,
                "10", 10, 20, "0.05", 0, 1);
        row.setUnknownUsageCallCount(1L);
        row.setUnknownCostCallCount(1L);
        service.rows = List.of(row);
        var summary = service.getQualitySummaries(null, null).getFirst();
        assertEquals(1, summary.unknownUsageCallCount());
        assertEquals(1, summary.unknownCostCallCount());
        assertEquals("UNKNOWN_INCOMPLETE", summary.usageMethod());
        org.junit.jupiter.api.Assertions.assertNull(summary.costEstimate());
    }

    @Test
    @SuppressWarnings("unchecked")
    void metricsUseBoundedLabelsAndCountAttemptsSeparatelyFromUsageRows() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(registry);
        var service = new CapturingLlmUsageLogService(provider);
        service.recordRequestInvocation(request("FAILED", 3, 3, null));
        assertEquals(1.0, registry.get("agentinvest.llm.calls").counter().count());
        assertEquals(3.0, registry.get("agentinvest.llm.attempts").counter().count());
        assertEquals(3.0, registry.get("agentinvest.llm.failed_attempts").counter().count());
        for (var meter : registry.getMeters()) {
            assertEquals(java.util.Set.of("role", "request_kind", "scope", "outcome"),
                    meter.getId().getTags().stream().map(io.micrometer.core.instrument.Tag::getKey)
                            .collect(java.util.stream.Collectors.toSet()));
        }
    }

    private LlmUsageRecorderPort.RequestInvocationRecordCommand request(
            String status, int attempts, int failed, LlmUsageRecorderPort.TokenUsage usage) {
        return new LlmUsageRecorderPort.RequestInvocationRecordCommand(7L, "request-1", "call-1", attempts,
                failed, "openai", "fake", "input", "output", 10L, status, null, usage, false);
    }

    private LlmUsageRecorderPort.TokenUsage detailedUsage() {
        return new LlmUsageRecorderPort.TokenUsage(10, 20, 6, 2, 15, 3);
    }

    private void assertDetailedUsage(LlmUsageLogEntity row) {
        assertEquals(10, row.getInputTokens());
        assertEquals(20, row.getOutputTokens());
        assertEquals(6, row.getCachedTokens());
        assertEquals(2, row.getCacheCreationTokens());
        assertEquals(15, row.getReasoningTokens());
        assertEquals(3, row.getToolUsePromptTokens());
        assertFalse(row.getUsageEstimated());
    }

    private void assertNoBreakdown(LlmUsageLogEntity row) {
        assertNull(row.getCachedTokens());
        assertNull(row.getCacheCreationTokens());
        assertNull(row.getReasoningTokens());
        assertNull(row.getToolUsePromptTokens());
    }

    @SuppressWarnings("unchecked")
    private CapturingLlmUsageLogService newService() {
        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        CapturingLlmUsageLogService service = new CapturingLlmUsageLogService(provider);
        ReflectionTestUtils.setField(service, "charsPerToken", 2.0D);
        ReflectionTestUtils.setField(service, "openaiInputCostPer1k", new BigDecimal("1.000"));
        ReflectionTestUtils.setField(service, "openaiOutputCostPer1k", new BigDecimal("2.000"));
        ReflectionTestUtils.setField(service, "deepseekInputCostPer1k", BigDecimal.ZERO);
        ReflectionTestUtils.setField(service, "deepseekOutputCostPer1k", BigDecimal.ZERO);
        ReflectionTestUtils.setField(service, "glmInputCostPer1k", BigDecimal.ZERO);
        ReflectionTestUtils.setField(service, "glmOutputCostPer1k", BigDecimal.ZERO);
        return service;
    }

    private static class CapturingLlmUsageLogService extends LlmUsageLogService {

        private LlmUsageLogEntity saved;
        private List<QualitySummaryRow> rows = List.of();

        CapturingLlmUsageLogService(ObjectProvider<MeterRegistry> meterRegistryProvider) {
            super(meterRegistryProvider);
        }

        @Override
        public boolean save(LlmUsageLogEntity entity) {
            this.saved = entity;
            return true;
        }

        @Override
        protected List<QualitySummaryRow> selectQualitySummaryRows(LocalDateTime startTime, LocalDateTime endTime) {
            return rows;
        }
    }

    private QualitySummaryRow summaryRow(
            String providerId,
            String modelName,
            String role,
            int callCount,
            int successCount,
            int failureCount,
            int fallbackCount,
            String avgDurationMs,
            int inputTokens,
            int outputTokens,
            String cost,
            int estimatedCallCount,
            int providerUsageCallCount
    ) {
        QualitySummaryRow row = new QualitySummaryRow();
        row.setProviderId(providerId);
        row.setModelName(modelName);
        row.setAgentRole(role);
        row.setCallCount((long) callCount);
        row.setSuccessCount((long) successCount);
        row.setFailureCount((long) failureCount);
        row.setFallbackCount((long) fallbackCount);
        row.setAvgDurationMs(new BigDecimal(avgDurationMs));
        row.setInputTokens((long) inputTokens);
        row.setOutputTokens((long) outputTokens);
        row.setCostEstimate(new BigDecimal(cost));
        row.setEstimatedCallCount((long) estimatedCallCount);
        row.setProviderUsageCallCount((long) providerUsageCallCount);
        return row;
    }
}
