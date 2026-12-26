package com.agentinvest.form.mcp;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class McpToolPermissionForm {

    @NotBlank(message = "MCP 工具名不能为空")
    private String toolName;

    private boolean allowed;
}
