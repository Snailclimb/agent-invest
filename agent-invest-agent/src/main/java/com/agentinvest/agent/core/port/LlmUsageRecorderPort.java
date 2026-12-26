package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;

public interface LlmUsageRecorderPort {

    String USAGE_METHOD_PROVIDER = "PROVIDER_USAGE";
    String USAGE_METHOD_CHAR_ESTIMATE = "CHAR_COUNT_ESTIMATE";
    String USAGE_METHOD_MIXED = "MIXED";
    String USAGE_METHOD_UNKNOWN_INCOMPLETE = "UNKNOWN_INCOMPLETE";

    void record(UsageRecordCommand command);

    void recordDirectInvocation(DirectInvocationRecordCommand command);

    /** 独立请求的逻辑调用汇总；不创建 AnalysisContext 或伪造分析会话。 */
    void recordRequestInvocation(RequestInvocationRecordCommand command);

    /** 每个模型流订阅一条逻辑调用；角色汇总不能再重复记入费用。 */
    void recordModelInvocation(ModelInvocationRecordCommand command);

    enum InvocationKind { STOCK_ANALYSIS, RESEARCH_QUERY }

    record ModelInvocationRecordCommand(
            Long userId, String sessionId, AgentRole role, InvocationKind kind,
            String callId, int attemptCount, int failedAttemptCount,
            String providerId, String modelName, long durationMs, String status,
            String errorType, TokenUsage providerUsage, boolean fallbackUsed
    ) {}

    record RequestInvocationRecordCommand(
            Long userId,
            String requestId,
            String callId,
            int attemptCount,
            int failedAttemptCount,
            String providerId,
            String modelName,
            String inputText,
            String outputText,
            Long durationMs,
            String status,
            String errorMessage,
            TokenUsage providerUsage,
            boolean fallbackUsed
    ) {}

    record UsageRecordCommand(
            AnalysisContext context,
            AgentRole role,
            String providerId,
            String modelName,
            AgentOutput output,
            Long durationMs,
            String status,
            String errorMessage,
            boolean fallbackUsed
    ) {}

    /** 明细是 input/output 的子集；null 表示未采集，SDK 返回的 0 也可能表示供应商未上报。 */
    record TokenUsage(Integer inputTokens, Integer outputTokens,
                      Integer cachedTokens, Integer cacheCreationTokens,
                      Integer reasoningTokens, Integer toolUsePromptTokens) {
        public TokenUsage(Integer inputTokens, Integer outputTokens) {
            this(inputTokens, outputTokens, null, null, null, null);
        }

        public boolean hasTokenCounts() {
            return inputTokens != null || outputTokens != null;
        }
    }

    record DirectInvocationRecordCommand(
            AnalysisContext context,
            AgentRole role,
            String providerId,
            String modelName,
            String inputText,
            String outputText,
            Long durationMs,
            String status,
            String errorMessage,
            TokenUsage providerUsage,
            boolean fallbackUsed
    ) {}
}
