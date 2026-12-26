package com.agentinvest.form.strategy;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class StrategySaveForm {
    @NotBlank(message = "策略名称不能为空")
    private String name;
    private String description;
    private String analysisMode;
    private Map<String, Object> defaultLlmConfig;
    private Map<String, Object> debateConfig;
    /** 策略级 MCP 服务 ID 列表 */
    private List<Number> mcpServers;
    /** 按 Agent 角色绑定的 MCP 服务 ID（key 为 role.code） */
    private Map<String, List<Number>> roleMcpServers;
    /** 资讯搜索 Provider：BOCHA / TAVILY / DEEPSEEK / AUTO */
    private String searchProvider;
    private Boolean isDefault;
    private Boolean isActive;
}
