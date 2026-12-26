package com.agentinvest.agent.application.prompt;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.PromptTemplate;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExecutionSnapshotTest {
    @Test
    void exportedEvidenceCannotRewriteStoredPromptOrSanitizedText() {
        var context = AnalysisContext.builder().build();
        var audit = context.getExecutionAudit();
        audit.template("RESEARCHER", () -> template(1, "original"));
        audit.captureText("skill:one", "captured");
        var snapshot = audit.snapshot(context);
        var evidence = (Map<?, ?>) snapshot.get("evidence");
        var prompt = (Map<?, ?>) evidence.get("prompt:RESEARCHER");
        var content = (Map<?, ?>) prompt.get("content");

        assertThatThrownBy(prompt::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(content::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(((Map<?, ?>) evidence.get("skill:one"))::clear)
                .isInstanceOf(UnsupportedOperationException.class);
        evidence.clear();

        assertThat(audit.snapshot(context).get("evidence").toString())
                .contains("original", "captured", "sha256", "version=1");
    }

    @Test
    void exportedSkillMetadataIsDetachedFromContextInBothDirections() {
        var skill = new com.agentinvest.agent.core.port.SkillKnowledgePort.SkillSnapshot(
                1L, "test", 1, "SYSTEM", "test", 1, java.util.List.of("RESEARCHER"));
        var skills = new java.util.ArrayList<>(java.util.List.of(skill));
        var context = AnalysisContext.builder().availableSkillSnapshots(skills).build();
        var audit = context.getExecutionAudit();
        var exported = (java.util.List<?>) audit.snapshot(context).get("skillMetadata");
        exported.clear();
        assertThat(context.getAvailableSkillSnapshots()).containsExactly(skill);

        var captured = (java.util.List<?>) audit.snapshot(context).get("skillMetadata");
        skills.clear();
        assertThat(captured).hasSize(1);
    }

    @Test
    void auditDoesNotHoldItsMonitorWhenReadingContext() {
        var audit = new com.agentinvest.agent.core.model.ExecutionAudit();
        var context = mock(AnalysisContext.class);
        when(context.getToolEvidenceSnapshots()).thenAnswer(invocation -> {
            assertThat(Thread.holdsLock(audit)).isFalse();
            return java.util.List.of();
        });
        assertThat(audit.snapshot(context)).containsEntry("complete", false);
    }

    @Test
    void concurrentStageCloseRecordsDurationExactlyOnce() throws Exception {
        var audit = new com.agentinvest.agent.core.model.ExecutionAudit();
        var stage = audit.stage("parallel");
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 20; i++) tasks.add(executor.submit(stage::close));
            for (var task : tasks) task.get();
        }
        var before = audit.durationsNanos();
        stage.close();
        assertThat(before).containsOnlyKeys("parallel");
        assertThat(audit.durationsNanos()).isEqualTo(before);
    }

    private PromptTemplate template(int version, String text) {
        return new PromptTemplate(1L, "RESEARCHER", version, "research", text, null, true, null, null);
    }

    @Test void activeVersionSwitchDoesNotChangeRunningSessionAndNextSessionSeesNewVersion() {
        var service = mock(PromptTemplateService.class);
        var current = new AtomicReference<>(template(1, "old"));
        when(service.freezeTemplates(any())).thenAnswer(i -> Map.of("RESEARCHER", current.get()));
        var manager = new PromptTemplateManager(service);
        var running = AnalysisContext.builder().build();
        manager.freeze(running);
        current.set(template(2, "new"));
        assertThat(manager.getPrompt("RESEARCHER", running)).isEqualTo("old");
        var next = AnalysisContext.builder().build();
        manager.freeze(next);
        assertThat(manager.getPrompt("RESEARCHER", next)).isEqualTo("new");
        assertThat(running.getExecutionAudit().snapshot(running).toString()).contains("version=1");
        verify(service, never()).getActiveTemplate(any());
    }

    @Test void concurrentDynamicResolutionPinsOneVersionAndSanitizesExport() throws Exception {
        var service = mock(PromptTemplateService.class);
        when(service.getActiveTemplate("DYNAMIC")).thenReturn(template(7, "authorization=secret-value sk-example12345678"));
        var manager = new PromptTemplateManager(service);
        var context = AnalysisContext.builder().build();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<String>>();
            for (int i = 0; i < 20; i++) tasks.add(executor.submit(() -> manager.getPrompt("DYNAMIC", context)));
            for (var task : tasks) assertThat(task.get()).contains("secret-value");
        }
        verify(service, times(1)).getActiveTemplate("DYNAMIC");
        String exported = context.getExecutionAudit().snapshot(context).toString();
        assertThat(exported).doesNotContain("secret-value", "sk-example12345678").contains("sha256", "SANITIZED_CONTENT");
    }

    @Test void truncationAndEvidenceLimitAreExplicitAndStageClosureIsIdempotent() {
        var context = AnalysisContext.builder().build();
        var audit = context.getExecutionAudit();
        audit.captureText("skill:one", "长".repeat(40000));
        for (int i = 0; i < 300; i++) audit.captureText("model:" + i, "sample");
        var stage = audit.stage("strategy");
        stage.close();
        var before = audit.durationsNanos();
        stage.close();
        assertThat(audit.durationsNanos()).isEqualTo(before);
        assertThat(audit.snapshot(context).toString()).contains("CONTENT_TRUNCATED", "EVIDENCE_LIMIT", "complete=false", "replaySupported=false");
    }
}
