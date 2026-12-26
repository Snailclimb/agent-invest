package com.agentinvest.mcp;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.mcp.client.McpClientManager;
import com.agentinvest.mcp.client.McpToolCallLogger;
import com.agentinvest.mcp.entity.McpServerConfigEntity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpToolResolverTest {

    @Test
    void resolveExternalTools_cacheIsolatedByRoleAndServerSet() {
        McpServerConfigService configService = mock(McpServerConfigService.class);
        McpClientManager clientManager = mock(McpClientManager.class);
        McpToolCallLogger logger = mock(McpToolCallLogger.class);

        McpServerConfigEntity researcherServer = server(1L, "research");
        McpServerConfigEntity technicalServer = server(2L, "technical");

        when(configService.findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.size() == 1 && ids.contains(1L)), any()))
                .thenReturn(List.of(researcherServer));
        when(configService.findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.size() == 1 && ids.contains(2L)), any()))
                .thenReturn(List.of(technicalServer));
        when(clientManager.listTools(any(McpServerConfigEntity.class))).thenReturn(List.of());

        McpToolResolver resolver = new McpToolResolver(configService, clientManager, logger);
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-1")
                .userId(7L)
                .stockCode("600519")
                .roleMcpServerIds(Map.of(
                        AgentRole.RESEARCHER.getCode(), List.of(1L),
                        AgentRole.TECHNICAL_ANALYST.getCode(), List.of(2L)))
                .build();

        resolver.resolveExternalTools(context, AgentRole.RESEARCHER);
        resolver.resolveExternalTools(context, AgentRole.TECHNICAL_ANALYST);

        verify(configService, times(1)).findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.size() == 1 && ids.contains(1L)), any());
        verify(configService, times(1)).findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.size() == 1 && ids.contains(2L)), any());
    }

    /**
     * 清理后缓存失效：下一次解析必须重新查库，证明 {@code clearSessionCache} 真的把条目删掉了。
     * 这是 AnalysisController 在 finally 里调用清理后，避免内存泄漏的关键行为。
     */
    @Test
    void clearSessionCache_forcesReloadOnNextResolve() {
        McpServerConfigService configService = mock(McpServerConfigService.class);
        McpClientManager clientManager = mock(McpClientManager.class);
        McpToolCallLogger logger = mock(McpToolCallLogger.class);

        when(configService.findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(1L)), any()))
                .thenReturn(List.of(server(1L, "research")));
        when(clientManager.listTools(any(McpServerConfigEntity.class))).thenReturn(List.of());

        McpToolResolver resolver = new McpToolResolver(configService, clientManager, logger);
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-1")
                .userId(7L)
                .stockCode("600519")
                .mcpServerIds(List.of(1L))
                .build();

        // 首次解析写入 session 缓存；再次解析命中缓存，不重复查库
        resolver.resolveExternalTools(context, AgentRole.RESEARCHER);
        resolver.resolveExternalTools(context, AgentRole.RESEARCHER);
        verify(configService, times(1)).findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(1L)), any());

        // 清理后缓存失效，下一次解析必须重新查库
        resolver.clearSessionCache("session-1");
        resolver.resolveExternalTools(context, AgentRole.RESEARCHER);
        verify(configService, times(2)).findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(1L)), any());
    }

    /**
     * 清理按 session 前缀隔离：清 session-1 不能误伤 session-2 的缓存条目。
     */
    @Test
    void clearSessionCache_onlyEvictsTargetSession() {
        McpServerConfigService configService = mock(McpServerConfigService.class);
        McpClientManager clientManager = mock(McpClientManager.class);
        McpToolCallLogger logger = mock(McpToolCallLogger.class);

        when(configService.findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(1L)), any()))
                .thenReturn(List.of(server(1L, "research")));
        when(configService.findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(2L)), any()))
                .thenReturn(List.of(server(2L, "technical")));
        when(clientManager.listTools(any(McpServerConfigEntity.class))).thenReturn(List.of());

        McpToolResolver resolver = new McpToolResolver(configService, clientManager, logger);
        AnalysisContext session1 = AnalysisContext.builder()
                .sessionId("session-1").userId(7L).stockCode("600519")
                .mcpServerIds(List.of(1L)).build();
        AnalysisContext session2 = AnalysisContext.builder()
                .sessionId("session-2").userId(7L).stockCode("000001")
                .mcpServerIds(List.of(2L)).build();

        resolver.resolveExternalTools(session1, AgentRole.RESEARCHER);
        resolver.resolveExternalTools(session2, AgentRole.RESEARCHER);

        // 只清 session-1
        resolver.clearSessionCache("session-1");

        resolver.resolveExternalTools(session1, AgentRole.RESEARCHER);
        resolver.resolveExternalTools(session2, AgentRole.RESEARCHER);

        // session-1 被清 → 重新查库(2 次)；session-2 未受影响(仍 1 次)
        verify(configService, times(2)).findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(1L)), any());
        verify(configService, times(1)).findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(2L)), any());
    }

    /**
     * 直接断言内部 sessionServerCache 在清理后为空，且清理前条目都以目标 session 为前缀。
     * 贴合「分析完成后断言 sessionServerCache 为空」的字面诉求。
     */
    @Test
    void clearSessionCache_emptiesInternalCacheMapForTargetSession() throws Exception {
        McpServerConfigService configService = mock(McpServerConfigService.class);
        McpClientManager clientManager = mock(McpClientManager.class);
        McpToolCallLogger logger = mock(McpToolCallLogger.class);

        when(configService.findEnabledByIdsForUser(
                argThat(ids -> ids != null && ids.contains(1L)), any()))
                .thenReturn(List.of(server(1L, "research")));
        when(clientManager.listTools(any(McpServerConfigEntity.class))).thenReturn(List.of());

        McpToolResolver resolver = new McpToolResolver(configService, clientManager, logger);
        AnalysisContext session1 = AnalysisContext.builder()
                .sessionId("session-1").userId(7L).stockCode("600519")
                .mcpServerIds(List.of(1L)).build();

        resolver.resolveExternalTools(session1, AgentRole.RESEARCHER);

        Map<String, List<McpServerConfigEntity>> cache = readSessionCache(resolver);
        assertThat(cache).isNotEmpty();
        assertThat(cache.keySet()).allMatch(key -> key.startsWith("session-1|"));

        resolver.clearSessionCache("session-1");
        assertThat(cache).isEmpty();
    }

    private McpServerConfigEntity server(Long id, String name) {
        McpServerConfigEntity server = new McpServerConfigEntity();
        server.setId(id);
        server.setName(name);
        server.setEnabled(Boolean.TRUE);
        return server;
    }

    @SuppressWarnings("unchecked")
    private Map<String, List<McpServerConfigEntity>> readSessionCache(McpToolResolver resolver) throws Exception {
        java.lang.reflect.Field field = McpToolResolver.class.getDeclaredField("sessionServerCache");
        field.setAccessible(true);
        return (Map<String, List<McpServerConfigEntity>>) field.get(resolver);
    }
}
