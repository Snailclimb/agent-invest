package com.agentinvest.llm.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * LLM 提供商配置视图对象
 * 用于返回前端展示
 */
@Data
public class LlmProviderConfigVO {

    /**
     * 提供商 ID（如 deepseek, openai, glm）
     */
    private String providerId;

    /**
     * 提供商名称
     */
    private String providerName;

    /**
     * 模型名称
     */
    private String modelName;

    /**
     * API 基础 URL
     */
    private String baseUrl;

    /**
     * 温度参数（0-2）
     */
    private BigDecimal temperature;

    /**
     * 最大 Token 数
     */
    private Integer maxTokens;

    /**
     * 是否启用
     */
    private Boolean activeFlag;

    /**
     * 排序顺序
     */
    private Integer sortOrder;

    /**
     * API Key 是否已配置
     */
    private Boolean apiKeyConfigured;
}
