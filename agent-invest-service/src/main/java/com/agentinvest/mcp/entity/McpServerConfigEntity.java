package com.agentinvest.mcp.entity;

import com.agentinvest.analysis.mybatis.JsonbTypeHandler;
import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务配置实体
 *
 * transport:
 *   STREAMABLE_HTTP — 优先支持
 *   SSE             — 兼容老的 MCP HTTP 实现
 *   STDIO           — 仅管理员/本地，生产默认禁用
 */
@Data
@TableName(value = "mcp_server_config", autoResultMap = true)
public class McpServerConfigEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String name;

    private String description;

    /** STREAMABLE_HTTP / SSE / STDIO */
    private String transport;

    private String endpoint;

    private String command;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private List<String> args;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, String> env;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, String> headers;

    /** 用户在本地显式批准可由 Agent 调用的远端工具名。 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private List<String> allowedTools;

    private Integer requestTimeoutMs;

    private Boolean enabled;

    private String lastTestStatus;

    private String lastTestMessage;

    private LocalDateTime lastTestAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
