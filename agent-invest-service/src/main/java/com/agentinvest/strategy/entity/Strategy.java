package com.agentinvest.strategy.entity;

import com.agentinvest.analysis.mybatis.JsonbTypeHandler;
import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 策略实体
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "strategy", autoResultMap = true)
public class Strategy {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String name;

    private String description;

    private String analysisMode;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> defaultLlmConfig;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> debateConfig;

    /** 策略级 MCP 服务 ID 列表（全角色默认生效） */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private List<Number> mcpServers;

    /** 按 Agent 角色绑定的 MCP 服务 ID，key = role.code */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, List<Number>> roleMcpServers;

    /** 资讯搜索 Provider：BOCHA / TAVILY / DEEPSEEK / AUTO */
    private String searchProvider;

    private Boolean isDefault;

    private Boolean isActive;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
