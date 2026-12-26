package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import io.agentscope.core.model.ChatUsage;

/** 将供应商 usage 快照映射为业务统计数据，不将明细重复计入总量。 */
public final class AgentScopeUsageMapper {
    private AgentScopeUsageMapper() {}

    public static TokenUsage toTokenUsage(ChatUsage usage) {
        if (usage == null) return null;
        return new TokenUsage(usage.getInputTokens(), usage.getOutputTokens(),
                usage.getCachedTokens(), usage.getCacheCreationTokens(),
                usage.getReasoningTokens(), usage.getToolUsePromptTokens());
    }
}
