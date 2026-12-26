package com.agentinvest.mcp;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.ExternalToolResolverPort;
import com.agentinvest.mcp.client.McpAgentToolAdapter;
import com.agentinvest.mcp.client.McpClientManager;
import com.agentinvest.mcp.client.McpToolCallLogger;
import com.agentinvest.mcp.entity.McpServerConfigEntity;
import io.agentscope.core.tool.AgentTool;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把策略绑定的 MCP 服务展开为可注入 Toolkit 的 AgentTool 列表。
 *
 * 选择规则：
 * 1. 若 roleMcpServerIds 包含当前 role.code，则只用该角色绑定。
 * 2. 否则使用 mcpServerIds（全策略默认）。
 *
 * 任一服务连接失败不中断 Agent，仅跳过并记录日志。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpToolResolver implements ExternalToolResolverPort {

    private final McpServerConfigService configService;
    private final McpClientManager clientManager;
    private final McpToolCallLogger logger;

    /** Per-session/role/server-set cache to avoid N+1 DB queries across parallel agents. Auto-evicts after analysis. */
    private final ConcurrentHashMap<String, List<McpServerConfigEntity>> sessionServerCache = new ConcurrentHashMap<>();

    @Override
    public List<AgentTool> resolveExternalTools(AnalysisContext context, AgentRole role) {
        if (context == null || role == null) {
            return Collections.emptyList();
        }

        String sessionId = context.getSessionId();
        Set<Long> serverIds = resolveServerIds(
                context.getMcpServerIds(),
                context.getRoleMcpServerIds(),
                role.getCode());
        if (serverIds.isEmpty()) {
            return Collections.emptyList();
        }

        // Batch-load server entities once for the same session + role + server set.
        // Role-level MCP bindings may differ in one session, so sessionId alone is not a safe cache key.
        String cacheKey = buildCacheKey(sessionId, role.getCode(), serverIds);
        List<McpServerConfigEntity> servers = sessionServerCache.computeIfAbsent(cacheKey,
                k -> configService.findEnabledByIdsForUser(serverIds, context.getUserId()));

        List<AgentTool> tools = new ArrayList<>();
        for (McpServerConfigEntity server : servers) {
            try {
                List<McpSchema.Tool> mcpTools = clientManager.listTools(server);
                for (McpSchema.Tool t : mcpTools) {
                    tools.add(new McpAgentToolAdapter(server, t, clientManager, configService, logger,
                            sessionId, context.getUserId(), role.getCode()));
                }
            } catch (Exception ex) {
                log.warn("mcp_resolve_skip server={} role={} err={}",
                        server.getName(), role.getCode(), ex.getMessage());
            }
        }
        log.info("mcp_tools_resolved session={} role={} servers={} tools={}",
                sessionId, role.getCode(), servers.size(), tools.size());
        return tools;
    }

    /**
     * Clear session cache after analysis completes to prevent memory leaks.
     */
    public void clearSessionCache(String sessionId) {
        if (sessionId == null) {
            return;
        }
        String prefix = sessionId + "|";
        sessionServerCache.keySet().removeIf(key -> key.startsWith(prefix));
    }

    private String buildCacheKey(String sessionId, String roleCode, Set<Long> serverIds) {
        String sortedIds = serverIds.stream()
                .sorted()
                .map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(","));
        return sessionId + "|" + roleCode + "|" + sortedIds;
    }

    private Set<Long> resolveServerIds(Collection<Long> defaultServers,
                                        Map<String, List<Long>> roleServers,
                                        String roleCode) {
        Set<Long> serverIds = new LinkedHashSet<>();
        List<Long> roleList = roleServers == null ? null : roleServers.get(roleCode);
        if (roleList != null && !roleList.isEmpty()) {
            serverIds.addAll(roleList);
        } else if (defaultServers != null) {
            serverIds.addAll(defaultServers);
        }
        return serverIds;
    }

}
