package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.strategy.ExecutionStrategy;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentOrchestratorSubscriptionTest {

    @Test
    void engineThrowsMissingOutputAndDoesNotOwnTerminalEvents() {
        ExecutionStrategy strategy = mock(ExecutionStrategy.class);
        when(strategy.getStrategyName()).thenReturn("PIPELINE");
        doNothing().when(strategy).execute(any(), any());
        ExecutionStrategyRegistry registry = new ExecutionStrategyRegistry(List.of(strategy));
        MemoryStorePort memoryStore = mock(MemoryStorePort.class);
        SkillKnowledgePort skills = mock(SkillKnowledgePort.class);
        when(skills.loadSkillKnowledgeForStrategy(any())).thenReturn(SkillKnowledgePort.SkillLoadResult.empty());
        AgentOrchestrator orchestrator = new AgentOrchestrator(
                registry, new ExecutionEventPublisher(), memoryStore, skills);
        AnalysisSession session = new AnalysisSession(AnalysisContext.builder()
                .sessionId("meeting-cleanup")
                .analysisMode("PIPELINE")
                .build());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> orchestrator.execute(session))
                .isInstanceOf(IllegalStateException.class);

        assertThat(session.getSubscribers()).isEmpty();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"success", "missing", "failed", "blank"})
    void onlySuccessfulFinalManagerOutputCompletesSession(String outcome) {
        boolean managerSucceeded = "success".equals(outcome);
        ExecutionStrategy strategy = mock(ExecutionStrategy.class);
        when(strategy.getStrategyName()).thenReturn("PIPELINE");
        var context = AnalysisContext.builder().sessionId("final-output").analysisMode("PIPELINE").build();
        if (managerSucceeded) {
            context.addAgentOutput(com.agentinvest.agent.core.model.AgentRole.PORTFOLIO_MANAGER,
                    com.agentinvest.agent.core.model.AgentOutput.success(
                            com.agentinvest.agent.core.model.AgentRole.PORTFOLIO_MANAGER, "最终结论", "摘要"));
        }
        if ("failed".equals(outcome)) {
            context.addAgentOutput(com.agentinvest.agent.core.model.AgentRole.PORTFOLIO_MANAGER,
                    com.agentinvest.agent.core.model.AgentOutput.failure(
                            com.agentinvest.agent.core.model.AgentRole.PORTFOLIO_MANAGER, "模板渲染失败"));
        }
        if ("blank".equals(outcome)) {
            context.addAgentOutput(com.agentinvest.agent.core.model.AgentRole.PORTFOLIO_MANAGER,
                    com.agentinvest.agent.core.model.AgentOutput.success(
                            com.agentinvest.agent.core.model.AgentRole.PORTFOLIO_MANAGER, " ", ""));
        }
        // 技术角色缺失不影响有效投资经理结论的完成；经理缺失则失败。
        var skills = mock(SkillKnowledgePort.class);
        when(skills.loadSkillKnowledgeForStrategy(any())).thenReturn(SkillKnowledgePort.SkillLoadResult.empty());
        var memory = mock(MemoryStorePort.class);
        var publisher = mock(ExecutionEventPublisher.class);
        var orchestrator = new AgentOrchestrator(new ExecutionStrategyRegistry(List.of(strategy)), publisher, memory, skills);
        var session = new AnalysisSession(context);
        var messages = new java.util.ArrayList<com.agentinvest.agent.core.model.AgentMessage>();
        session.start();
        session.addSubscriber(messages::add);
        if (managerSucceeded) {
            org.assertj.core.api.Assertions.assertThatCode(() -> orchestrator.execute(session)).doesNotThrowAnyException();
        } else {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> orchestrator.execute(session))
                    .isInstanceOf(IllegalStateException.class);
        }
        // 引擎返回时仍为 RUNNING；应用服务提交后才负责终态和订阅清理。
        assertThat(session.getStatus()).isEqualTo(AnalysisSession.SessionStatus.RUNNING);
        assertThat(messages).isEmpty();
        org.mockito.Mockito.verify(memory, org.mockito.Mockito.never()).persistContext(any());
        org.mockito.Mockito.verify(publisher, org.mockito.Mockito.never()).publishSessionComplete(any());
    }
}
