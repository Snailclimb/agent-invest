package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.AgentRole;

public interface AgentPromptProviderPort {

    String getPrompt(AgentRole role);

    default String getPrompt(String key, com.agentinvest.agent.core.model.AnalysisContext context) {
        throw new UnsupportedOperationException("Named prompt provider required: " + key);
    }

    default String getPrompt(AgentRole role, com.agentinvest.agent.core.model.AnalysisContext context) {
        return getPrompt(role);
    }
}
