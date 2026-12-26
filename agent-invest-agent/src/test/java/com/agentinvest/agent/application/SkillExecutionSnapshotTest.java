package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.*;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.skill.InMemoryAgentSkillRepository;
import com.agentinvest.agent.core.strategy.ExecutionStrategy;
import io.agentscope.core.skill.AgentSkill;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SkillExecutionSnapshotTest {
    private SkillKnowledgePort.SkillLoadResult version(int version, String content) {
        var skill = AgentSkill.builder().name("valuation").description("估值规则")
                .skillContent(content).source("test").putMetadata("skillId", "skill-1").build();
        return new SkillKnowledgePort.SkillLoadResult(List.of(skill), List.of(
                new SkillKnowledgePort.SkillSnapshot(1L, "valuation", version, "test", skill.getSkillId(), 1, List.of())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void editingSkillAfterLoadDoesNotChangeRunningRepositoryOrAuditAndNextExecutionUsesNewVersion() {
        var old = version(1, "旧规则：先核对来源");
        var updated = version(2, "新规则：先核对时点");
        var active = new AtomicReference<>(old);
        var skills = mock(SkillKnowledgePort.class);
        when(skills.loadSkillKnowledgeForStrategy(any())).thenAnswer(inv -> active.get());
        var strategy = mock(ExecutionStrategy.class);
        when(strategy.getStrategyName()).thenReturn("PIPELINE");
        doAnswer(inv -> {
            AnalysisContext context = inv.getArgument(0);
            var repository = new InMemoryAgentSkillRepository(context.getAvailableSkills());
            active.set(updated); // 模拟加载完成后另一个请求保存 Skill 新版本。
            String loaded = repository.getSkill("valuation").getSkillContent();
            context.addAgentOutput(AgentRole.TECHNICAL_ANALYST,
                    AgentOutput.success(AgentRole.TECHNICAL_ANALYST, loaded, loaded));
            return null;
        }).when(strategy).execute(any(), any());
        var orchestrator = new AgentOrchestrator(new ExecutionStrategyRegistry(List.of(strategy)),
                new ExecutionEventPublisher(), mock(MemoryStorePort.class), skills);
        var first = AnalysisContext.builder().sessionId("old-session").targetRoles(List.of("TECHNICAL_ANALYST")).build();
        orchestrator.execute(new AnalysisSession(first));
        var next = AnalysisContext.builder().sessionId("new-session").targetRoles(List.of("TECHNICAL_ANALYST")).build();
        orchestrator.execute(new AnalysisSession(next));
        assertThat(first.getAgentOutputs().get(AgentRole.TECHNICAL_ANALYST).getFullOutput()).startsWith("旧规则");
        assertThat(next.getAgentOutputs().get(AgentRole.TECHNICAL_ANALYST).getFullOutput()).startsWith("新规则");
        assertThat(first.getAvailableSkillSnapshots().getFirst().skillVersion()).isEqualTo(1);
        assertThat(next.getAvailableSkillSnapshots().getFirst().skillVersion()).isEqualTo(2);
        var oldEvidence = (Map<String, Object>) first.getExecutionAudit().snapshot(first).get("evidence");
        var newEvidence = (Map<String, Object>) next.getExecutionAudit().snapshot(next).get("evidence");
        var oldText = (Map<String, Object>) oldEvidence.get("skill:" + old.skills().getFirst().getSkillId());
        var newText = (Map<String, Object>) newEvidence.get("skill:" + updated.skills().getFirst().getSkillId());
        assertThat(oldText.get("text")).isEqualTo("旧规则：先核对来源");
        assertThat(newText.get("text")).isEqualTo("新规则：先核对时点");
        assertThat(oldText.get("sha256")).isNotEqualTo(newText.get("sha256"));
        verify(skills).persistSessionSkillSnapshots("old-session", old.snapshots());
        verify(skills).persistSessionSkillSnapshots("new-session", updated.snapshots());
    }
}
