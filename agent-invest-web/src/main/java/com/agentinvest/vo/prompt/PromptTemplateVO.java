package com.agentinvest.vo.prompt;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
public class PromptTemplateVO {
    private Long id;
    private String agentRole;
    private Integer version;
    private String name;
    private String content;
    private Map<String, Object> variables;
    private Boolean isActive;
    private String description;
    private LocalDateTime createdAt;
}
