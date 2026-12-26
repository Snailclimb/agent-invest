package com.agentinvest.agent.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * llm_usage_log 表实体
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("llm_usage_log")
public class LlmUsageLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String sessionId;

    private String requestKind;

    private String recordScope;

    private String requestId;

    private String callId;

    private Integer attemptCount;

    private Integer failedAttemptCount;

    private String agentRole;

    private String providerId;

    private String modelName;

    private Integer inputTokens;

    private Integer outputTokens;

    /** 以下明细已包含在 input/output 中；null 表示未采集或调用用量不完整。 */
    private Integer cachedTokens;

    private Integer cacheCreationTokens;

    private Integer reasoningTokens;

    private Integer toolUsePromptTokens;

    private BigDecimal costEstimate;

    private Integer durationMs;

    private String status;

    private String errorMessage;

    private Boolean fallbackUsed;

    private Boolean usageEstimated;

    private String usageMethod;

    private LocalDateTime createdAt;
}
