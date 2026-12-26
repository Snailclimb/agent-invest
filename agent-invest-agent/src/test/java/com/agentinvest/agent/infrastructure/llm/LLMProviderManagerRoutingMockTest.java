package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.port.LlmProviderPort.ProviderOption;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.infrastructure.persistence.mapper.LlmProviderConfigQueryMapper;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.security.OutboundHttpClientFactory;
import com.agentinvest.security.OutboundUrlValidator;
import com.agentinvest.common.util.SensitiveDataEncryptor;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * {@link LLMProviderManager} 路由与 {@link LlmProviderPort#resolveRoutedInvocation} 的纯 Mock 测试：
 * 不注册真实 API Key、不发起 HTTP，仅验证「健康 provider 优先 / 不健康时智能选择」与弹性调用链可执行。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LLMProviderManagerRoutingMockTest {

    @Mock
    private StrategyLlmRoutingService strategyLlmRoutingService;
    @Mock
    private LlmProviderConfigQueryMapper llmProviderConfigQueryMapper;
    @Mock
    private LLMSmartRoutingService smartRoutingService;
    @Mock
    private OpenAIChatModel deepseekChatModel;
    @Mock
    private OpenAIChatModel glmChatModel;

    @Mock
    private LlmResilienceDecorator resilienceDecorator;

    @Mock
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @Mock
    private SensitiveDataEncryptor sensitiveDataEncryptor;

    @Mock
    private OutboundUrlValidator outboundUrlValidator;
    @Mock
    private OutboundHttpClientFactory outboundHttpClientFactory;

    private LLMProviderManager manager;

    @BeforeEach
    void setUp() {
        when(llmProviderConfigQueryMapper.selectActiveProviders()).thenReturn(List.of());

        when(resilienceDecorator.executeWithResilience(anyString(), any(), any()))
                .thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(2)).get());

        manager = new LLMProviderManager(
                strategyLlmRoutingService,
                llmProviderConfigQueryMapper,
                resilienceDecorator,
                smartRoutingService,
                sensitiveDataEncryptor,
                outboundUrlValidator,
                outboundHttpClientFactory
        );
        ReflectionTestUtils.setField(manager, "defaultProvider", "deepseek");

        @SuppressWarnings("unchecked")
        Map<String, OpenAIChatModel> models =
                (Map<String, OpenAIChatModel>) ReflectionTestUtils.getField(manager, "models");
        models.put("deepseek", deepseekChatModel);
        models.put("glm", glmChatModel);

        @SuppressWarnings("unchecked")
        Map<String, String> modelNames = (Map<String, String>) ReflectionTestUtils.getField(manager, "modelNames");
        modelNames.put("deepseek", "deepseek-chat");
        modelNames.put("glm", "glm-4.7");
        modelNames.put("default", "deepseek-chat");

        when(strategyLlmRoutingService.resolveAgentProviderId(any(), any())).thenReturn("deepseek");
        when(strategyLlmRoutingService.resolveStrategyDefaultProviderId(any())).thenReturn(null);

        when(deepseekChatModel.getModelName()).thenReturn("deepseek-chat");
        when(glmChatModel.getModelName()).thenReturn("glm-4.7");
    }

    @Test
    void debateOptionsExposeTheModelsRegisteredForExecutionWithoutTheDefaultAlias() {
        assertThat(manager.availableProviderOptions()).containsExactly(
                new ProviderOption("deepseek", "deepseek-chat"),
                new ProviderOption("glm", "glm-4.7"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void executionPinsAllRolesAndDirectDebatersBeforeProviderConfigurationChanges() {
        when(smartRoutingService.isProviderHealthy("deepseek")).thenReturn(true);
        var context = com.agentinvest.agent.core.model.AnalysisContext.builder().strategyId(1L).build();
        manager.freezeExecutionModels(context);
        var oldRole = context.getPinnedModels().get("TECHNICAL_ANALYST");
        var oldDebater = context.getPinnedModels().get("direct:deepseek:DEBATER_1");
        ((Map<String, String>) ReflectionTestUtils.getField(manager, "modelNames")).put("deepseek", "new-model");
        manager.freezeExecutionModels(context);
        assertThat(context.getPinnedModels().get("TECHNICAL_ANALYST")).isSameAs(oldRole);
        assertThat(context.getPinnedModels().get("direct:deepseek:DEBATER_1")).isSameAs(oldDebater);
        assertThat(oldRole.modelName()).isEqualTo("deepseek-chat");
        assertThat(oldDebater.modelName()).isEqualTo("deepseek-chat");
        var next = com.agentinvest.agent.core.model.AnalysisContext.builder().strategyId(1L).build();
        manager.freezeExecutionModels(next);
        assertThat(next.getPinnedModels().get("TECHNICAL_ANALYST").modelName()).isEqualTo("new-model");
    }

    @Test
    void resolveRoutedInvocationUsesConfiguredProviderWhenHealthy() {
        when(smartRoutingService.isProviderHealthy("deepseek")).thenReturn(true);

        RoutedInvocation inv = manager.resolveRoutedInvocation(1L, AgentRole.SENTIMENT_ANALYST);

        assertThat(inv.providerId()).isEqualTo("deepseek");
        assertThat(inv.model().getModelName()).isEqualTo("deepseek-chat");
        assertThat(inv.modelName()).isEqualTo("deepseek-chat");
    }

    @Test
    void resolveRoutedInvocationFallsBackWhenConfiguredProviderUnhealthy() {
        when(smartRoutingService.isProviderHealthy("deepseek")).thenReturn(false);
        when(smartRoutingService.selectBestProvider(anySet(), any(), eq(false))).thenReturn("glm");

        RoutedInvocation inv = manager.resolveRoutedInvocation(1L, AgentRole.RESEARCHER);

        assertThat(inv.providerId()).isEqualTo("glm");
        assertThat(inv.fallbackReason()).isEqualTo("CONFIGURED_PROVIDER_UNHEALTHY");
        assertThat(inv.model().getModelName()).isEqualTo("glm-4.7");
        assertThat(inv.modelName()).isEqualTo("glm-4.7");
    }

    @Test
    void getModelAndGetProviderIdMatchSameRoutedProvider() {
        when(smartRoutingService.isProviderHealthy("deepseek")).thenReturn(false);
        when(smartRoutingService.selectBestProvider(anySet(), any(), eq(false))).thenReturn("glm");

        Model m = manager.getModel(2L, AgentRole.TECHNICAL_ANALYST);
        String pid = manager.getProviderId(2L, AgentRole.TECHNICAL_ANALYST);
        String name = manager.getModelName(2L, AgentRole.TECHNICAL_ANALYST);

        assertThat(m.getModelName()).isEqualTo("glm-4.7");
        assertThat(pid).isEqualTo("glm");
        assertThat(name).isEqualTo("glm-4.7");
    }

    @Test
    void resolveRoutedInvocationFailsClearlyWhenAllProvidersAreUnhealthy() {
        when(smartRoutingService.isProviderHealthy("deepseek")).thenReturn(false);
        when(smartRoutingService.selectBestProvider(anySet(), any(), eq(false))).thenReturn(null);

        assertThatThrownBy(() -> manager.resolveRoutedInvocation(1L, AgentRole.RESEARCHER))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo(ResultCode.LLM_PROVIDER_UNAVAILABLE.getCode());
                    assertThat(ex.getMessage()).contains("均不可用");
                });
    }

    @Test
    void executeWithResilienceRunsSupplierWithoutRealLlmCall() {
        when(smartRoutingService.isProviderHealthy("deepseek")).thenReturn(true);

        String out = manager.executeWithResilience("deepseek", AgentRole.RESEARCHER, () -> "done");

        assertThat(out).isEqualTo("done");
    }

    @Test
    void executeWithResilienceDelegatesToDecorator() {
        when(smartRoutingService.isProviderHealthy("deepseek")).thenReturn(true);
        when(resilienceDecorator.executeWithResilience(eq("deepseek"), eq(AgentRole.SENTIMENT_ANALYST), any()))
                .thenReturn("resilience-result");

        String out = manager.executeWithResilience("deepseek", AgentRole.SENTIMENT_ANALYST, () -> "original");

        assertThat(out).isEqualTo("resilience-result");
    }

    @Test
    void selectBestProviderReturnsNullWhenAllProvidersAreUnhealthy() {
        LLMSmartRoutingService realSmart = new LLMSmartRoutingService(circuitBreakerRegistry);

        when(circuitBreakerRegistry.circuitBreaker("deepseek")).thenAnswer(inv -> openBreaker("deepseek"));
        when(circuitBreakerRegistry.circuitBreaker("deepseek-critical")).thenAnswer(inv -> openBreaker("dc"));
        when(circuitBreakerRegistry.circuitBreaker("glm")).thenAnswer(inv -> openBreaker("glm"));
        when(circuitBreakerRegistry.circuitBreaker("glm-critical")).thenAnswer(inv -> openBreaker("gc"));

        String picked = realSmart.selectBestProvider(
                Set.of("glm", "deepseek"),
                AgentRole.SENTIMENT_ANALYST,
                false
        );

        assertThat(picked).isNull();
    }

    @Test
    void failureWithoutLatencySampleDoesNotMakeProviderPermanentlyUnhealthy() {
        LLMSmartRoutingService realSmart = new LLMSmartRoutingService(circuitBreakerRegistry);
        realSmart.recordFailure("deepseek");

        assertThat(realSmart.isProviderHealthy("deepseek")).isTrue();
        assertThat(realSmart.getProviderStatus("deepseek").avgLatencyMs()).isZero();
    }

    @Test
    void equalScoresUseCallerProviderOrderAsStableTieBreaker() {
        LLMSmartRoutingService realSmart = new LLMSmartRoutingService(circuitBreakerRegistry);
        Set<String> providers = new LinkedHashSet<>(List.of("provider-b", "provider-a"));

        String picked = realSmart.selectBestProvider(providers, null, false);

        assertThat(picked).isEqualTo("provider-b");
    }

    private static CircuitBreaker openBreaker(String name) {
        CircuitBreaker cb = CircuitBreaker.ofDefaults(name);
        cb.transitionToOpenState();
        return cb;
    }
}
