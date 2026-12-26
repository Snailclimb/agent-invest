package com.agentinvest.research;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.LlmProviderPort;
import com.agentinvest.agent.infrastructure.llm.LLMSmartRoutingService;
import com.agentinvest.agent.infrastructure.llm.LlmResilienceDecorator;
import com.agentinvest.agent.infrastructure.llm.LlmRetryExceptionPredicate;
import com.agentinvest.agent.infrastructure.llm.ResilientAgentScopeModel;
import com.agentinvest.market.MarketNewsService;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.exception.OpenAIException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchDataFetcherRetryTest {
    private final Model raw = mock(Model.class);
    private final LlmProviderPort providers = mock(LlmProviderPort.class);
    private final MarketNewsService news = mock(MarketNewsService.class);
    private final com.agentinvest.agent.core.port.LlmUsageRecorderPort recorder =
            mock(com.agentinvest.agent.core.port.LlmUsageRecorderPort.class);
    private final ResearchDataFetcher fetcher = new ResearchDataFetcher(news, providers, recorder);
    private final AnalysisContext context = AnalysisContext.builder().stockCode("600519").stockName("贵州茅台").build();

    @BeforeEach
    void configure() {
        var retries = RetryRegistry.of(RetryConfig.custom().maxAttempts(3).waitDuration(Duration.ofMillis(1))
                .retryOnException(new LlmRetryExceptionPredicate()).build());
        var decorator = new LlmResilienceDecorator(CircuitBreakerRegistry.ofDefaults(), retries,
                BulkheadRegistry.ofDefaults(), RateLimiterRegistry.ofDefaults());
        var model = new ResilientAgentScopeModel(raw, "test", AgentRole.RESEARCHER, decorator,
                mock(LLMSmartRoutingService.class));
        when(providers.hasAvailableModel()).thenReturn(true);
        when(providers.resolveRoutedInvocation(null, AgentRole.RESEARCHER))
                .thenReturn(new LlmProviderPort.RoutedInvocation(model, "test", "test", false));
        // 旧实现若仍调用外层同步重试，测试会实际重试，而不是让 mock 默认值掩盖缺陷。
        when(providers.executeWithResilience(anyString(), any(), any())).thenAnswer(invocation -> {
            Supplier<Object> supplier = invocation.getArgument(2);
            return decorator.executeWithResilience("test", AgentRole.RESEARCHER, supplier);
        });
        when(news.listHotNews(anyString(), anyInt())).thenReturn(List.of());
    }

    @Test
    void budgetExhaustionDoesNotFallBackToMoreSearches() {
        var budget = new com.agentinvest.agent.core.model.AnalysisExecutionBudget(Duration.ofSeconds(10), 1, 10);
        context.setExecutionBudget(budget);
        when(raw.stream(any(), any(), any())).thenReturn(Flux.error(new OpenAIException("test", 503, "")));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> fetcher.fetchFromWeb(context))
                .isInstanceOf(com.agentinvest.agent.core.model.AnalysisBudgetException.class);
        verify(raw).stream(any(), any(), any());
        assertThat(usage().status()).isEqualTo("FAILED");
        verify(news, never()).listHotNews(anyString(), anyInt());
        assertThat(budget.snapshot().modelCalls()).isEqualTo(1);
    }

    @Test
    void partialQueryFailureDoesNotRetryOrReachSearch() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.concat(
                Flux.just(response("失败片段\n污染词")), Flux.error(new OpenAIException("test", 503, ""))));
        fetcher.fetchFromWeb(context);
        verify(raw).stream(any(), any(), any());
        assertThat(queries()).containsExactly("贵州茅台 最新研报 机构评级", "贵州茅台 业绩快报 公告 解读", "贵州茅台 券商观点 投资建议");
        verify(providers, never()).executeWithResilience(anyString(), any(), any());
    }

    @Test
    void preResponseTransientErrorUsesOnlyModelRetryThenSearchesRecoveredQueries() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.error(new OpenAIException("test", 503, "")),
                Flux.just(response("贵州茅台研报\n贵州茅台公告\n贵州茅台评级")));
        fetcher.fetchFromWeb(context);
        verify(raw, times(2)).stream(any(), any(), any());
        assertThat(queries()).containsExactly("贵州茅台研报", "贵州茅台公告", "贵州茅台评级");
        var usage = usage();
        assertThat(usage.attemptCount()).isEqualTo(2);
        assertThat(usage.failedAttemptCount()).isEqualTo(1);
        assertThat(usage.kind()).isEqualTo(com.agentinvest.agent.core.port.LlmUsageRecorderPort.InvocationKind.RESEARCH_QUERY);
        assertThat(usage.status()).isEqualTo("COMPLETED");
        verify(providers, never()).executeWithResilience(anyString(), any(), any());
    }

    @Test
    void routingFailureFallsBackWithoutCallingModel() {
        when(providers.resolveRoutedInvocation(null, AgentRole.RESEARCHER)).thenThrow(new IllegalStateException("unhealthy"));
        fetcher.fetchFromWeb(context);
        verify(raw, never()).stream(any(), any(), any());
        org.mockito.Mockito.verifyNoInteractions(recorder);
        assertThat(queries()).containsExactly("贵州茅台 最新研报 机构评级", "贵州茅台 业绩快报 公告 解读", "贵州茅台 券商观点 投资建议");
    }

    private com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand usage() {
        var captor = ArgumentCaptor.forClass(com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand.class);
        verify(recorder).recordModelInvocation(captor.capture());
        return captor.getValue();
    }

    private List<String> queries() {
        var captor = ArgumentCaptor.forClass(String.class);
        verify(news, times(3)).listHotNews(captor.capture(), anyInt());
        return captor.getAllValues();
    }

    private ChatResponse response(String text) {
        return ChatResponse.builder().content(List.of(TextBlock.builder().text(text).build())).build();
    }
}
