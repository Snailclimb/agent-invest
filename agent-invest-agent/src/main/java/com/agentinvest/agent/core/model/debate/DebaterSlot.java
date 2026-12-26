package com.agentinvest.agent.core.model.debate;

import com.agentinvest.agent.core.model.AgentRole;
import lombok.Builder;
import lombok.Data;

/**
 * 辩手运行时槽位
 */
@Data
@Builder
public class DebaterSlot {
    private String id;           // "DEBATER_1"
    private AgentRole role;      // AgentRole.DEBATER_1
    private String label;        // "DeepSeek"（用于前端显示和 prompt 中引用）
    private String providerId;    // 对应 llm_provider_config 的 provider_id（如 "deepseek"、"glm"）
    private String framework;    // MULTI_PERSPECTIVE 模式下的分析框架描述，其他模式为 null
    private String stanceHint;   // ADVERSARIAL 模式下的立场指令文本，其他模式为 null
}
