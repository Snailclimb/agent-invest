package com.agentinvest.agent.core.model;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ConcurrentMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class AnalysisContextConcurrencyTest {
    @Test
    void ordinaryFailureCanBeExplicitlyRetried() {
        AnalysisContext context = AnalysisContext.builder().build();
        AgentRole role = AgentRole.RESEARCHER;
        context.markAgentRunning(role);
        context.markAgentFailed(role, "temporary failure");
        context.markAgentRunning(role);
        var recovered = AgentOutput.success(role, "recovered", "thesis");
        context.addAgentOutput(role, recovered);
        context.markAgentCompleted(role, recovered);

        assertEquals("COMPLETED", context.getExecutionTrace().get(role).getStatus());
        assertEquals("recovered", context.getAgentOutputs().get(role).getFullOutput());
    }

    @Test
    void returnedOutputsAndTraceCannotOverwriteContext() {
        AnalysisContext context = AnalysisContext.builder().build();
        AgentRole role = AgentRole.RESEARCHER;
        var output = AgentOutput.success(role, "original", "thesis");
        context.markAgentRunning(role);
        context.addAgentOutput(role, output);
        output.setFullOutput("changed input");
        var snapshot = context.getAgentOutputs();
        snapshot.get(role).setFullOutput("changed snapshot");
        snapshot.clear();
        context.getExecutionTrace().get(role).setStatus("FAILED");
        context.getCoreTheses().clear();

        assertEquals("original", context.getAgentOutputs().get(role).getFullOutput());
        assertEquals("RUNNING", context.getExecutionTrace().get(role).getStatus());
        assertEquals("thesis", context.getResearcherCoreThesis());
    }

    @Test
    void immutableBuilderInputsAndSetterInputsStillAllowLifecycleWrites() {
        AnalysisContext context = AnalysisContext.builder()
                .agentOutputs(java.util.Map.of())
                .coreTheses(java.util.Map.of())
                .executionTrace(java.util.Map.of())
                .build();
        AgentRole role = AgentRole.RESEARCHER;
        context.markAgentRunning(role);
        var running = context.getExecutionTrace().get(role);
        var output = AgentOutput.success(role, "output", "thesis");
        context.addAgentOutput(role, output);
        context.markAgentCompleted(role, output);
        assertEquals("RUNNING", running.getStatus());
        assertEquals("COMPLETED", context.getExecutionTrace().get(role).getStatus());

        context.setAgentOutputs(java.util.Map.of(role, output));
        context.setCoreTheses(java.util.Map.of(role, "thesis"));
        context.setExecutionTrace(java.util.Map.copyOf(context.getExecutionTrace()));
        context.markAgentTimedOut(role, "timeout");
        context.markAgentRunning(role);
        context.addAgentOutput(role, output);
        context.markAgentCompleted(role, output);
        assertEquals("FAILED", context.getExecutionTrace().get(role).getStatus());
        assertEquals(null, context.getAgentOutputs().get(role));
    }

    @Test
    void concurrentlyStartedRolesDoNotLoseTracesAfterNullInitialization() throws Exception {
        AnalysisContext context = AnalysisContext.builder().executionTrace(null).build();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (AgentRole role : AgentRole.values()) {
                tasks.add(executor.submit(() -> {
                    start.await();
                    context.markAgentRunning(role);
                    return null;
                }));
            }
            start.countDown();
            for (var task : tasks) task.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals(AgentRole.values().length, context.getExecutionTrace().size());
    }


    @Test
    void agentOutputMaps_areConcurrentByDefaultAndAfterLazyInit() {
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-1")
                .stockCode("600519")
                .build();

        assertInstanceOf(ConcurrentMap.class, context.getAgentOutputs());
        assertInstanceOf(ConcurrentMap.class, context.getCoreTheses());

        context.setAgentOutputs(null);
        context.setCoreTheses(null);
        context.addAgentOutput(AgentRole.TECHNICAL_ANALYST, AgentOutput.success(
                AgentRole.TECHNICAL_ANALYST, "技术分析完成", "技术面偏强"));

        assertInstanceOf(ConcurrentMap.class, context.getAgentOutputs());
        assertInstanceOf(ConcurrentMap.class, context.getCoreTheses());
        assertEquals("技术面偏强", context.getTechnicalCoreThesis());
    }

    @Test
    void failedRoleRejectsLateCompletionAndOutputFromCancelledTask() {
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-timeout")
                .stockCode("600519")
                .build();
        AgentRole role = AgentRole.TECHNICAL_ANALYST;

        context.markAgentRunning(role);
        context.markAgentTimedOut(role, "supplemental timeout");
        context.addAgentOutput(role, AgentOutput.success(role, "late output", "late thesis"));
        context.markAgentCompleted(role, AgentOutput.success(role, "late output", "late thesis"));

        assertEquals("FAILED", context.getExecutionTrace().get(role).getStatus());
        assertEquals(null, context.getTechnicalCoreThesis());
        assertEquals(null, context.getAgentOutputs().get(role));
    }
}
