package com.agentinvest.form.mcp;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class McpServerSaveForm {

    @NotBlank(message = "MCP 服务名称不能为空")
    private String name;

    private String description;

    /** STREAMABLE_HTTP / SSE / STDIO */
    private String transport;

    private String endpoint;

    private String command;

    private List<String> args;

    private Map<String, String> env;

    private Map<String, String> headers;

    private Integer requestTimeoutMs;

    private Boolean enabled;
}
