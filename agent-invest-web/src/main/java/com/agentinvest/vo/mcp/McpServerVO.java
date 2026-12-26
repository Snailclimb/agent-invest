package com.agentinvest.vo.mcp;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class McpServerVO {
    private Long id;
    private String name;
    private String description;
    private String transport;
    private String endpoint;
    private String command;
    private List<String> args;
    private Map<String, String> env;
    private Map<String, String> headers;
    private List<String> allowedTools;
    private Integer requestTimeoutMs;
    private Boolean enabled;
    private String lastTestStatus;
    private String lastTestMessage;
    private LocalDateTime lastTestAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
