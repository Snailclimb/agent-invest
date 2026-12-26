package com.agentinvest.agent.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 提示词模板实体
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "prompt_template", autoResultMap = true)
public class PromptTemplateEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String agentRole;

    private Integer version;

    private String name;

    private String content;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> variables;

    /**
     * 是否启用
     * 注: 使用 Boolean 包装类型 + @JsonProperty 确保 JSON 序列化一致性
     */
    @JsonProperty("isActive")
    @TableField("is_active")
    private Boolean isActive;

    private String description;

    private LocalDateTime createdAt;
}
