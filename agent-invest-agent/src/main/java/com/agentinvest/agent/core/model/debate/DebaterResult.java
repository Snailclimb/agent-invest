package com.agentinvest.agent.core.model.debate;

import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 单个辩手在一轮中的执行结果
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DebaterResult {
    private static final Set<String> VALID_STANCES = Set.of("BULLISH", "BEARISH", "NEUTRAL");

    private String debaterId;          // "DEBATER_1"
    private String providerId;         // "deepseek"
    private String providerLabel;      // "DeepSeek"
    private String modelName;          // "deepseek-chat"
    private String stance;             // BULLISH / BEARISH / NEUTRAL
    private Double confidence;         // 0.0-1.0
    private String coreArgument;       // <core_argument> 标签内容
    private String fullOutput;         // 完整输出
    private boolean failed;            // 是否执行失败
    private String failureReason;      // 失败原因

    /**
     * 历史记录可能来自旧版本，进入反驳和仲裁前仍需做一次防御性校验。
     */
    public boolean isUsable() {
        return !failed
                && stance != null
                && VALID_STANCES.contains(stance)
                && confidence != null
                && Double.isFinite(confidence)
                && confidence >= 0D
                && confidence <= 1D
                && coreArgument != null
                && !coreArgument.isBlank()
                && fullOutput != null
                && !fullOutput.isBlank();
    }
}
