package com.agentinvest.agent.core.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalysisContextToolEvidenceTest {
    @Test
    void completingEvidenceDoesNotMutateBuilderSuppliedElements() {
        var evidence = ToolEvidenceSnapshot.builder().roleCode("RESEARCHER").toolCallId("call")
                .status("RUNNING").build();
        var supplied = new java.util.ArrayList<>(java.util.List.of(evidence));
        var context = AnalysisContext.builder().toolEvidenceSnapshots(supplied).build();
        context.completeToolEvidence(AgentRole.RESEARCHER, "call", "quote", "output", true);

        assertEquals("RUNNING", evidence.getStatus());
        assertEquals("SUCCESS", context.getToolEvidenceSnapshots().getFirst().getStatus());
        supplied.clear();
        assertEquals(1, context.getToolEvidenceSnapshots().size());
    }

    @Test
    void immutableEvidenceInputIsWritableAndReadsAreDetachedSnapshots() {
        AnalysisContext context = AnalysisContext.builder().toolEvidenceSnapshots(java.util.List.of()).build();
        context.startToolEvidence(AgentRole.RESEARCHER, "call", "quote");
        var running = context.getToolEvidenceSnapshots().getFirst();
        context.completeToolEvidence(AgentRole.RESEARCHER, "call", "quote", "output", true);
        assertEquals("RUNNING", running.getStatus());
        var completed = context.getToolEvidenceSnapshots().getFirst();
        completed.setOutput("tampered");
        assertEquals("output", context.getToolEvidenceSnapshots().getFirst().getOutput());

        context.setToolEvidenceSnapshots(java.util.List.of(completed));
        completed.setOutput("changed again");
        assertEquals("tampered", context.getToolEvidenceSnapshots().getFirst().getOutput());
    }


    @Test
    void recordsSanitizedToolEvidenceWithIntegrityHash() {
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-evidence")
                .build();

        context.startToolEvidence(AgentRole.RESEARCHER, "call-1", "search_news");
        context.recordToolEvidenceInput(
                AgentRole.RESEARCHER,
                "call-1",
                "search_news",
                "{\"query\":\"茅台\",\"apiKey\":\"top-secret\"}");
        context.completeToolEvidence(
                AgentRole.RESEARCHER,
                "call-1",
                "search_news",
                "{\"authorization\":\"Bearer abc123\",\"items\":[1,2]}",
                true);

        ToolEvidenceSnapshot evidence = context.getToolEvidenceSnapshots().getFirst();
        assertEquals("RESEARCHER", evidence.getRoleCode());
        assertEquals("SUCCESS", evidence.getStatus());
        assertFalse(evidence.getInput().contains("top-secret"));
        assertFalse(evidence.getOutput().contains("abc123"));
        assertTrue(evidence.getInput().contains("***"));
        assertNotNull(evidence.getInputHash());
        assertNotNull(evidence.getOutputHash());
        assertNotNull(evidence.getStartedAt());
        assertNotNull(evidence.getCompletedAt());
        assertTrue(evidence.getDurationMs() >= 0L);
    }

    @Test
    void capsEvidenceCountToProtectSessionState() {
        AnalysisContext context = AnalysisContext.builder().sessionId("bounded").build();

        for (int i = 0; i < AnalysisContext.MAX_TOOL_EVIDENCE_ITEMS + 5; i++) {
            String callId = "call-" + i;
            context.startToolEvidence(AgentRole.TECHNICAL_ANALYST, callId, "get_kline");
            context.completeToolEvidence(
                    AgentRole.TECHNICAL_ANALYST, callId, "get_kline", "{}", true);
        }

        assertEquals(AnalysisContext.MAX_TOOL_EVIDENCE_ITEMS, context.getToolEvidenceSnapshots().size());
    }
}
