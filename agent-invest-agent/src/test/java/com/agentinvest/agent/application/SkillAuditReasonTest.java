package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillUsageAuditRecord;
import com.agentinvest.agent.core.strategy.ExecutionStrategy;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SkillAuditReasonTest {

    @ParameterizedTest
    @CsvSource({
            "SKILL_BOX, false,     , false, SKILL_BOX_NOT_LOADED",
            "SKILL_BOX, false,     , true,  SKILL_BOX_NOT_LOADED",
            "SKILL_BOX, true, false, false, SKILL_LOAD_FAILED",
            "SKILL_BOX, true, false, true,  SKILL_LOAD_FAILED",
            "SKILL_BOX, true, true,  false, OUTPUT_NOT_REFERENCED",
            "SKILL_BOX, true, true,  true,",
            "SKILL_BOX, true,     ,  false,",
            "DIRECT_PROMPT, false, , false, OUTPUT_NOT_REFERENCED",
            "DIRECT_PROMPT, false, , true,"
    })
    void persistsLoadOutcomeIndependentlyOfTextMatches(String mode, boolean requested, Boolean succeeded,
                                                       boolean referenced, String expectedReason) {
        var context = AnalysisContext.builder().sessionId("audit-test").targetRoles(List.of("RESEARCHER")).build();
        var audit = new SkillUsageAuditRecord();
        var strategy = mock(ExecutionStrategy.class);
        when(strategy.getStrategyName()).thenReturn("PIPELINE");
        doAnswer(invocation -> {
            audit.setInjectionMode(mode);
            audit.setLoadRequested(requested);
            audit.setLoadSucceeded(succeeded);
            audit.setReferencedInOutput(referenced);
            context.addSkillUsageAudit(audit);
            context.addAgentOutput(AgentRole.RESEARCHER, AgentOutput.success(AgentRole.RESEARCHER, "报告", "论点"));
            return null;
        }).when(strategy).execute(any(), any());
        var skills = mock(SkillKnowledgePort.class);
        when(skills.loadSkillKnowledgeForStrategy(any())).thenReturn(SkillKnowledgePort.SkillLoadResult.empty());
        var orchestrator = new AgentOrchestrator(new ExecutionStrategyRegistry(List.of(strategy)),
                new ExecutionEventPublisher(), mock(MemoryStorePort.class), skills);

        orchestrator.execute(new AnalysisSession(context));

        verify(skills).persistSkillUsageAudits("audit-test", List.of(audit));
        assertThat(audit.getMissingReason()).isEqualTo(expectedReason);
        assertThat(audit.getReferencedInOutput()).isEqualTo(referenced);
    }
}
