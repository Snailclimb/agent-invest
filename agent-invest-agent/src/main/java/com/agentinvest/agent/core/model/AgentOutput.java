package com.agentinvest.agent.core.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Agent 输出结构
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AgentOutput implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Agent 角色
     */
    private AgentRole role;

    /**
     * 完整输出内容
     */
    private String fullOutput;

    /**
     * 核心论点（不超过200字）
     */
    private String coreThesis;

    /**
     * 立场（BULLISH/BEARISH/NEUTRAL）
     */
    private String stance;

    /**
     * 输入 Token 数
     */
    private Integer inputTokens;

    /**
     * 输出 Token 数
     */
    private Integer outputTokens;

    /**
     * Token 统计是否为估算值
     */
    private Boolean usageEstimated;

    /**
     * Token 统计来源，例如 PROVIDER_USAGE / CHAR_COUNT_ESTIMATE
     */
    private String usageMethod;

    /**
     * 执行耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 执行状态
     */
    private AgentStatus status;

    /**
     * 错误信息
     */
    private String errorMessage;

    /**
     * 完成时间
     */
    private LocalDateTime completedAt;

    /**
     * Agent 执行状态
     */
    public enum AgentStatus {
        PENDING,
        RUNNING,
        COMPLETED,
        FAILED,
        TIMEOUT
    }

    // ==================== 静态工厂方法 ====================

    /**
     * 创建成功输出
     */
    public static AgentOutput success(AgentRole role, String fullOutput, String coreThesis) {
        return AgentOutput.builder()
                .role(role)
                .fullOutput(fullOutput)
                .coreThesis(coreThesis)
                .status(AgentStatus.COMPLETED)
                .completedAt(LocalDateTime.now())
                .build();
    }

    /**
     * 创建失败输出
     */
    public static AgentOutput failure(AgentRole role, String errorMessage) {
        return AgentOutput.builder()
                .role(role)
                .status(AgentStatus.FAILED)
                .errorMessage(errorMessage)
                .completedAt(LocalDateTime.now())
                .build();
    }
}
