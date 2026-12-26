package com.agentinvest.agent.core.model;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 提示词模板领域模型。
 */
public record PromptTemplate(
        Long id,
        String agentRole,
        Integer version,
        String name,
        String content,
        Map<String, Object> variables,
        Boolean active,
        String description,
        LocalDateTime createdAt
) {}
