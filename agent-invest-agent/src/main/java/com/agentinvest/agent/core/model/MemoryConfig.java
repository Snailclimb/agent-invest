package com.agentinvest.agent.core.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户级 Agent 记忆配置。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MemoryConfig {

    private Boolean enabled;

    /**
     * 预留：未来用于指定摘要压缩模型，当前不参与记忆生成或注入逻辑。
     */
    private String summaryModel;

    private Integer recentRoundsKeep;

    /**
     * 预留：未来用于触发摘要压缩，当前仅保存配置。
     */
    private Integer compressionThreshold;

    private Integer maxKeyFacts;
    private Integer summaryMaxLength;

    public MemoryConfig copy() {
        return new MemoryConfig(
                enabled,
                summaryModel,
                recentRoundsKeep,
                compressionThreshold,
                maxKeyFacts,
                summaryMaxLength
        );
    }
}
