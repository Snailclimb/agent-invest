package com.agentinvest.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.agentinvest.agent.application.debate.DebateConfigResolver;
import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.mcp.McpServerConfigService;
import com.agentinvest.strategy.entity.Strategy;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StrategyServiceTest {

    @Test
    void malformedMcpBindingsAreRejectedBeforeCreateOrUpdate() {
        McpServerConfigService mcpService = mock(McpServerConfigService.class);
        StrategyService service = spy(new StrategyService(
                mock(AnalysisSessionMapper.class), mcpService, mock(DebateConfigResolver.class)));
        doReturn(Strategy.builder().userId(42L).build()).when(service).getById(9L);
        Strategy invalidGlobal = Strategy.builder().mcpServers(Arrays.asList(1, null)).build();
        Strategy invalidRole = Strategy.builder()
                .roleMcpServers(Collections.singletonMap("RESEARCHER", null)).build();

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> service.createStrategy(invalidGlobal))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
                    .hasMessageContaining("mcpServers[1]");
            assertThatThrownBy(() -> service.updateStrategy(9L, invalidRole))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
                    .hasMessageContaining("roleMcpServers.RESEARCHER");
        }

        verify(service, never()).save(any(Strategy.class));
        verify(service, never()).updateById(any(Strategy.class));
        verifyNoInteractions(mcpService);
    }

    @Test
    void createDebateStrategyValidatesAndStoresResolvedSnapshotConfiguration() {
        DebateConfigResolver resolver = mock(DebateConfigResolver.class);
        McpServerConfigService mcpService = mock(McpServerConfigService.class);
        StrategyService service = spy(new StrategyService(
                mock(AnalysisSessionMapper.class),
                mcpService,
                resolver));
        doReturn(true).when(service).save(any(Strategy.class));
        Map<String, Object> rawConfig = Map.of("mode", "ADVERSARIAL");
        DebateConfig resolved = new DebateConfig(
                "ADVERSARIAL",
                1,
                List.of(
                        Map.of("providerId", "glm", "label", "GLM"),
                        Map.of("providerId", "deepseek", "label", "DeepSeek")),
                4000);
        when(resolver.resolve(rawConfig)).thenReturn(resolved);
        Strategy strategy = Strategy.builder()
                .analysisMode("debate")
                .debateConfig(rawConfig)
                .isDefault(false)
                .build();

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            service.createStrategy(strategy);
        }

        verify(resolver).resolve(rawConfig);
        assertThat(strategy.getUserId()).isEqualTo(42L);
        assertThat(strategy.getAnalysisMode()).isEqualTo("DEBATE");
        assertThat(strategy.getDebateConfig()).isEqualTo(resolved.toMap());
    }
}
