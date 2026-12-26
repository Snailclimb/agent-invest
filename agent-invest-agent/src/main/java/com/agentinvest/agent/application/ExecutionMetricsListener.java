package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 只以固定角色和阶段作为标签，避免会话 ID 造成指标基数增长。 */
@Component
@RequiredArgsConstructor
public class ExecutionMetricsListener implements ExecutionListener {
    private final MeterRegistry registry;
    private void agent(AgentRole role, String phase) {
        registry.counter("agentinvest.agent.lifecycle", "role", role.getCode(), "phase", phase).increment();
    }
    private void session(String phase) {
        registry.counter("agentinvest.session.lifecycle", "phase", phase).increment();
    }
    @Override public void onAgentStart(AgentRole role, AnalysisContext context) { agent(role, "started"); }
    @Override public void onAgentComplete(AgentRole role, AgentOutput output) { agent(role, "completed"); }
    @Override public void onAgentError(AgentRole role, Throwable error) { agent(role, "failed"); }
    @Override public void onSessionStart(AnalysisSession value) { session("started"); }
    @Override public void onSessionComplete(AnalysisSession value) { session("completed"); }
    @Override public void onSessionError(AnalysisSession value, Throwable error) { session("failed"); }
}
