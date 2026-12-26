package com.agentinvest.agent.core.model;

import java.math.BigDecimal;

/**
 * LLM 调用质量聚合结果。
 */
public record LlmUsageQualitySummary(
        String providerId,
        String modelName,
        String agentRole,
        long callCount,
        long successCount,
        long failureCount,
        long fallbackCount,
        BigDecimal successRate,
        BigDecimal avgDurationMs,
        long inputTokens,
        long outputTokens,
        BigDecimal costEstimate,
        long estimatedCallCount,
        long providerUsageCallCount,
        boolean usageEstimated,
        String usageMethod,
        long unknownUsageCallCount,
        long unknownCostCallCount
) {}
