package com.agentinvest.mcp.client;

import com.agentinvest.mcp.mapper.McpToolCallLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class McpToolCallLogger {

    private final McpToolCallLogMapper mapper;

    @Async
    public void record(String sessionId, Long userId, String roleCode,
                       Long serverId, String serverName, String toolName,
                       int latencyMs, boolean success, String errorMessage) {
        try {
            McpToolCallLog row = new McpToolCallLog();
            row.setSessionId(sessionId);
            row.setUserId(userId);
            row.setRoleCode(roleCode);
            row.setServerId(serverId);
            row.setServerName(serverName);
            row.setToolName(toolName);
            row.setLatencyMs(latencyMs);
            row.setSuccess(success);
            row.setErrorMessage(errorMessage);
            mapper.insert(row);
        } catch (Exception ex) {
            log.warn("mcp_tool_call_log_persist_failed err={}", ex.getMessage());
        }
        log.debug("mcp_tool_call session={} role={} server={}({}) tool={} latency={}ms success={} err={}",
                sessionId, roleCode, serverName, serverId, toolName, latencyMs, success, errorMessage);
    }
}
