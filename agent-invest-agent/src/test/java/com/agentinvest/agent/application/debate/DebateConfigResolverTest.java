package com.agentinvest.agent.application.debate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.agent.core.port.LlmProviderPort;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DebateConfigResolverTest {

    private LlmProviderPort providerPort;
    private DebateConfigResolver resolver;

    @BeforeEach
    void setUp() {
        providerPort = mock(LlmProviderPort.class);
        when(providerPort.availableProviderIds())
                .thenReturn(List.of("glm", "deepseek", "openai"));
        resolver = new DebateConfigResolver(providerPort);
    }

    @Test
    void resolveAutoConfigurationUsesStableProviderOrderAndSnapshotsSlots() {
        DebateConfig config = resolver.resolve(Map.of(
                "mode", "ADVERSARIAL",
                "rounds", 2,
                "maxInputTokensPerDebater", 5000));

        assertThat(config.debaterModels())
                .extracting(model -> model.get("providerId"))
                .containsExactly("glm", "deepseek", "openai");
        assertThat(config.rounds()).isEqualTo(2);
        assertThat(config.maxInputTokensPerDebater()).isEqualTo(5000);
        assertThat(config.toMap()).containsKey("debaterModels");
    }

    @Test
    void resolveRejectsDuplicateOrUnavailableConfiguredProviders() {
        assertThatThrownBy(() -> resolver.resolve(Map.of(
                "debaterModels", List.of(
                        Map.of("providerId", "glm"),
                        Map.of("providerId", "glm")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不同");

        assertThatThrownBy(() -> resolver.resolve(Map.of(
                "debaterModels", List.of(
                        Map.of("providerId", "glm"),
                        Map.of("providerId", "disabled-provider")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不可用");
    }

    @Test
    void resolveRejectsTooFewOrTooManyConfiguredProviders() {
        assertThatThrownBy(() -> resolver.resolve(Map.of(
                "debaterModels", List.of(Map.of("providerId", "glm")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2");

        assertThatThrownBy(() -> resolver.resolve(Map.of(
                "debaterModels", List.of(
                        Map.of("providerId", "glm"),
                        Map.of("providerId", "deepseek"),
                        Map.of("providerId", "openai"),
                        Map.of("providerId", "fourth")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("3");
    }

    @Test
    void resolveRejectsAutoConfigurationWhenFewerThanTwoProvidersAreAvailable() {
        when(providerPort.availableProviderIds()).thenReturn(List.of("glm"));

        assertThatThrownBy(() -> resolver.resolve(Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("至少需要 2");
    }

    @Test
    void resolveRejectsMalformedExplicitEntries() {
        assertThatThrownBy(() -> resolver.resolve(Map.of(
                "debaterModels", List.of("glm", Map.of("providerId", "deepseek")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("providerId");
        assertThatThrownBy(() -> resolver.resolve(Map.of(
                "debaterModels", List.of(
                        Map.of("providerId", " "),
                        Map.of("providerId", "deepseek")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("非空");
    }

    @Test
    void resolveNormalizesProviderIdsAndLabels() {
        DebateConfig config = resolver.resolve(Map.of(
                "debaterModels", List.of(
                        Map.of("providerId", " glm ", "label", " 智谱 "),
                        Map.of("providerId", "deepseek", "label", " "))));

        assertThat(config.debaterModels().get(0))
                .containsEntry("providerId", "glm")
                .containsEntry("label", "智谱");
        assertThat(config.debaterModels().get(1))
                .containsEntry("providerId", "deepseek")
                .containsEntry("label", "deepseek");
    }
}
