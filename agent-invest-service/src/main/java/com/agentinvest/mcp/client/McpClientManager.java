package com.agentinvest.mcp.client;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.mcp.entity.McpServerConfigEntity;
import com.agentinvest.security.OutboundUrlValidator;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP 客户端管理器。
 *
 * 职责：
 * - 把 {@link McpServerConfigEntity} 转成 AgentScope 的 {@link McpClientWrapper}
 * - 提供 testConnection / listTools / callTool
 * - 对 client 实例和 tool 列表做短 TTL 缓存
 *
 * 缓存键为 serverId。当配置 updatedAt 变化或显式 invalidate 时丢弃旧连接。
 */
@Slf4j
@Component
public class McpClientManager {

    /** 客户端实例缓存（按 serverId） */
    private final Map<Long, CachedClient> clientCache = new ConcurrentHashMap<>();
    /** 工具列表缓存（按 serverId） */
    private final Map<Long, CachedTools> toolsCache = new ConcurrentHashMap<>();

    private final OutboundUrlValidator outboundUrlValidator;

    public McpClientManager(OutboundUrlValidator outboundUrlValidator) {
        this.outboundUrlValidator = outboundUrlValidator;
    }

    @Value("${agentinvest.mcp.allow-stdio:false}")
    private boolean allowStdio;

    @Value("${agentinvest.mcp.tool-list-ttl-seconds:60}")
    private long toolListTtlSeconds;

    @Value("${agentinvest.mcp.client-ttl-seconds:600}")
    private long clientTtlSeconds;

    @SuppressWarnings("resource")
    public List<McpSchema.Tool> listTools(McpServerConfigEntity config) {
        long id = config.getId();
        CachedTools cached = toolsCache.get(id);
        if (cached != null && cached.isFresh(toolListTtlSeconds) && cached.signature.equals(signatureOf(config))) {
            return cached.tools;
        }
        McpClientWrapper client = obtainClient(config);
        try {
            List<McpSchema.Tool> tools = client.listTools().block(timeout(config));
            if (tools == null) tools = Collections.emptyList();
            toolsCache.put(id, new CachedTools(signatureOf(config), tools, Instant.now()));
            return tools;
        } catch (Exception ex) {
            log.warn("mcp_list_tools_failed id={} name={} err={}", id, config.getName(), ex.getMessage());
            throw new BusinessException(ResultCode.MCP_SERVER_CONNECT_FAILED,
                    "获取 MCP 工具列表失败: " + rootMessage(ex));
        }
    }

    @SuppressWarnings("resource")
    public McpSchema.CallToolResult callTool(McpServerConfigEntity config, String toolName, Map<String, Object> args) {
        McpClientWrapper client = obtainClient(config);
        return client.callTool(toolName, args == null ? Map.of() : args).block(timeout(config));
    }

    @SuppressWarnings("resource")
    public TestResult testConnection(McpServerConfigEntity config) {
        try {
            invalidate(config.getId());
            McpClientWrapper client = obtainClient(config);
            List<McpSchema.Tool> tools = client.listTools().block(timeout(config));
            int count = tools != null ? tools.size() : 0;
            return new TestResult(true, "连接成功，发现 " + count + " 个工具", count);
        } catch (Exception ex) {
            log.warn("mcp_test_connection_failed id={} name={} err={}",
                    config.getId(), config.getName(), ex.getMessage());
            return new TestResult(false, rootMessage(ex), 0);
        }
    }

    public void invalidate(Long serverId) {
        if (serverId == null) return;
        CachedClient cc = clientCache.remove(serverId);
        if (cc != null) {
            safeClose(cc.client);
        }
        toolsCache.remove(serverId);
    }

    public McpClientWrapper obtainClient(McpServerConfigEntity config) {
        long id = config.getId();
        String sig = signatureOf(config);

        // Fast path: cache hit with matching signature and fresh TTL
        CachedClient cached = clientCache.get(id);
        if (cached != null && cached.signature.equals(sig) && cached.isFresh(clientTtlSeconds)) {
            return cached.client;
        }

        if (!Boolean.TRUE.equals(config.getEnabled())) {
            throw new BusinessException(ResultCode.MCP_SERVER_DISABLED, "MCP 服务已禁用: " + config.getName());
        }

        // Build new client (may happen concurrently — last writer wins, old is closed)
        McpClientWrapper client = build(config);
        try {
            suppressSseListenerError(client);
            client.initialize().block(timeout(config));
        } catch (Exception ex) {
            safeClose(client);
            throw new BusinessException(ResultCode.MCP_SERVER_CONNECT_FAILED,
                    "连接 MCP 服务失败: " + rootMessage(ex));
        }

        CachedClient prev = clientCache.put(id, new CachedClient(sig, client, Instant.now()));
        if (prev != null && prev != cached) {
            safeClose(prev.client);
        }
        return client;
    }

    private McpClientWrapper build(McpServerConfigEntity config) {
        String transport = config.getTransport() == null ? "STREAMABLE_HTTP" : config.getTransport();
        McpClientBuilder builder = McpClientBuilder.create(safeClientName(config));

        switch (transport) {
            case "STREAMABLE_HTTP" -> {
                requireEndpoint(config);
                builder.streamableHttpTransport(config.getEndpoint())
                        .customizeStreamableHttpClient(new com.agentinvest.security.OutboundHttpClientFactory(outboundUrlValidator)::customizeJdkClient);
            }
            case "SSE" -> {
                requireEndpoint(config);
                builder.sseTransport(config.getEndpoint())
                        .customizeSseClient(new com.agentinvest.security.OutboundHttpClientFactory(outboundUrlValidator)::customizeJdkClient);
            }
            case "STDIO" -> {
                if (!allowStdio) {
                    throw new BusinessException(ResultCode.MCP_TRANSPORT_FORBIDDEN,
                            "STDIO MCP 在当前环境被禁用");
                }
                if (config.getCommand() == null || config.getCommand().isBlank()) {
                    throw new BusinessException(ResultCode.BAD_REQUEST, "STDIO 必须提供 command");
                }
                List<String> args = config.getArgs() != null ? config.getArgs() : List.of();
                Map<String, String> env = config.getEnv() != null ? config.getEnv() : Map.of();
                builder.stdioTransport(config.getCommand(), args, env);
            }
            default -> throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的 transport: " + transport);
        }

        if (config.getHeaders() != null && !config.getHeaders().isEmpty()) {
            builder.headers(config.getHeaders());
        }
        Duration timeout = timeout(config);
        builder.timeout(timeout).initializationTimeout(timeout);
        return builder.buildSync();
    }

    private void requireEndpoint(McpServerConfigEntity config) {
        if (config.getEndpoint() == null || config.getEndpoint().isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "endpoint 不能为空");
        }
        outboundUrlValidator.validateHttpUrl(config.getEndpoint(), "MCP endpoint");
    }

    private Duration timeout(McpServerConfigEntity config) {
        int ms = config.getRequestTimeoutMs() != null && config.getRequestTimeoutMs() > 0
                ? config.getRequestTimeoutMs() : 30000;
        return Duration.ofMillis(ms);
    }

    private String safeClientName(McpServerConfigEntity config) {
        String raw = "agentinvest-" + config.getId() + "-" + (config.getName() == null ? "mcp" : config.getName());
        return raw.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private String signatureOf(McpServerConfigEntity config) {
        StringBuilder sb = new StringBuilder();
        sb.append(config.getTransport()).append('|')
                .append(config.getEndpoint()).append('|')
                .append(config.getCommand()).append('|')
                .append(config.getRequestTimeoutMs()).append('|')
                .append(config.getEnabled()).append('|')
                .append(config.getUpdatedAt());
        if (config.getHeaders() != null) sb.append('|').append(config.getHeaders().hashCode());
        if (config.getArgs() != null) sb.append('|').append(config.getArgs().hashCode());
        if (config.getEnv() != null) sb.append('|').append(config.getEnv().hashCode());
        return sb.toString();
    }

    private void safeClose(McpClientWrapper client) {
        try {
            if (client != null) client.close();
        } catch (Exception ex) {
            log.debug("mcp_client_close_error {}", ex.getMessage());
        }
    }

    private String rootMessage(Throwable ex) {
        Throwable cur = ex;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        String msg = cur.getMessage();
        return msg == null ? cur.getClass().getSimpleName() : msg;
    }

    /**
     * Streamable HTTP 传输在 initialize 成功后自动 GET 打开 SSE 监听流。
     * 部分 MCP 服务端（如 Tavily）不支持此 GET，返回 405。
     * 这不影响 POST 请求（工具调用正常），但会在 reactive 错误处理器打出 ERROR 日志。
     * 通过反射设置 transport 的 exceptionHandler 将其降级为 DEBUG。
     *
     * 兼容说明：当前 MCP SDK 没有公开的 exceptionHandler 配置入口；
     * 后续 SDK 提供官方 API 后，再用公开 API 替换这段反射适配。
     */
    private void suppressSseListenerError(McpClientWrapper wrapper) {
        try {
            Object transport = extractTransport(wrapper);
            if (transport instanceof HttpClientStreamableHttpTransport httpTransport) {
                httpTransport.setExceptionHandler(ex ->
                        log.debug("mcp_sse_listener_suppressed (non-blocking): {}", ex.getMessage()));
            }
        } catch (NoSuchFieldException e) {
            log.debug("mcp_exception_handler_setup_skipped (field not found, SDK may have changed): {}",
                    e.getMessage());
        } catch (IllegalAccessException e) {
            log.debug("mcp_exception_handler_setup_skipped (access denied): {}", e.getMessage());
        }
    }

    private Object extractTransport(Object wrapper) throws NoSuchFieldException, IllegalAccessException {
        // McpSyncClientWrapper.client → McpSyncClient
        Field clientField = wrapper.getClass().getDeclaredField("client");
        clientField.setAccessible(true);
        Object syncClient = clientField.get(wrapper);

        // McpSyncClient.delegate → McpAsyncClient
        Field delegateField = syncClient.getClass().getDeclaredField("delegate");
        delegateField.setAccessible(true);
        Object asyncClient = delegateField.get(syncClient);

        // McpAsyncClient.transport → McpClientTransport
        Field transportField = asyncClient.getClass().getDeclaredField("transport");
        transportField.setAccessible(true);
        return transportField.get(asyncClient);
    }

    @PreDestroy
    public void shutdown() {
        for (CachedClient c : new ArrayList<>(clientCache.values())) {
            safeClose(c.client);
        }
        clientCache.clear();
        toolsCache.clear();
    }

    public record TestResult(boolean success, String message, int toolCount) {}

    private record CachedClient(String signature, McpClientWrapper client, Instant cachedAt)
            implements TtlFresh {}

    private record CachedTools(String signature, List<McpSchema.Tool> tools, Instant cachedAt)
            implements TtlFresh {}

    private interface TtlFresh {
        Instant cachedAt();
        default boolean isFresh(long ttlSeconds) {
            return Duration.between(cachedAt(), Instant.now()).getSeconds() < ttlSeconds;
        }
    }
}
