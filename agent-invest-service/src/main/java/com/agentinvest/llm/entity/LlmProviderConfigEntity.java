package com.agentinvest.llm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * LLM Provider 配置实体
 */
@Data
@TableName("llm_provider_config")
public class LlmProviderConfigEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String providerId;

    private String providerName;

    private String modelName;

    private String apiKeyEncrypted;

    private String baseUrl;

    private BigDecimal temperature;

    private Integer maxTokens;

    /**
     * 是否启用
     * 注: 使用 Boolean 包装类型 + @JsonProperty 确保 JSON 序列化一致性
     */
    @JsonProperty("isActive")
    @TableField("is_active")
    private Boolean isActive;

    private Integer sortOrder;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
