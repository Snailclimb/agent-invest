package com.agentinvest.llm.vo;

import com.agentinvest.agent.core.model.LlmUsageQualitySummary;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmUsageQualityVO {

    private String providerId;
    private String modelName;
    private String agentRole;
    private long callCount;
    private long successCount;
    private long failureCount;
    private long fallbackCount;
    private BigDecimal successRate;
    private BigDecimal avgDurationMs;
    private long inputTokens;
    private long outputTokens;
    private BigDecimal costEstimate;
    private long estimatedCallCount;
    private long providerUsageCallCount;
    private boolean usageEstimated;
    private String usageMethod;
    private long unknownUsageCallCount;
    private long unknownCostCallCount;

    public static LlmUsageQualityVO from(LlmUsageQualitySummary summary) {
        return LlmUsageQualityVO.builder()
                .providerId(summary.providerId())
                .modelName(summary.modelName())
                .agentRole(summary.agentRole())
                .callCount(summary.callCount())
                .successCount(summary.successCount())
                .failureCount(summary.failureCount())
                .fallbackCount(summary.fallbackCount())
                .successRate(summary.successRate())
                .avgDurationMs(summary.avgDurationMs())
                .inputTokens(summary.inputTokens())
                .outputTokens(summary.outputTokens())
                .costEstimate(summary.costEstimate())
                .estimatedCallCount(summary.estimatedCallCount())
                .providerUsageCallCount(summary.providerUsageCallCount())
                .usageEstimated(summary.usageEstimated())
                .usageMethod(summary.usageMethod())
                .unknownUsageCallCount(summary.unknownUsageCallCount())
                .unknownCostCallCount(summary.unknownCostCallCount())
                .build();
    }
}
