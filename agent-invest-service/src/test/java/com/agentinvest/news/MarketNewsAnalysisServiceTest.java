package com.agentinvest.news;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.port.LlmProviderPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.infrastructure.llm.LlmResilienceDecorator;
import com.agentinvest.agent.infrastructure.llm.LLMSmartRoutingService;
import com.agentinvest.agent.infrastructure.llm.ResilientAgentScopeModel;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import com.agentinvest.analysis.AnalysisAdmissionService;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MarketNewsAnalysisServiceTest {
    private final LlmProviderPort llm = mock(LlmProviderPort.class);
    private final AnalysisAdmissionService admission = mock(AnalysisAdmissionService.class);
    private final LlmUsageRecorderPort recorder = mock(LlmUsageRecorderPort.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MarketNewsAnalysisService service = new MarketNewsAnalysisService(llm, admission, recorder, meters);

    @Test
    void rejectedAdmissionPropagatesAndNeverInvokesModel() {
        when(llm.hasAvailableModel()).thenReturn(true);
        doThrow(new BusinessException(ResultCode.SERVICE_UNAVAILABLE)).when(admission).admit(42L);
        assertThatThrownBy(() -> service.analyze(42L, "测试标题", "内容"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(503));
        verify(llm, never()).resolveRoutedInvocation(null, AgentRole.RESEARCHER);
        verifyNoInteractions(recorder);
    }

    @Test
    void admissionPrecedesModelRouting() {
        when(llm.hasAvailableModel()).thenReturn(true);
        when(llm.resolveRoutedInvocation(null, AgentRole.RESEARCHER)).thenThrow(new IllegalStateException("test"));
        service.analyze(42L, "测试标题", "内容");
        var order = inOrder(admission, llm);
        order.verify(admission).admit(42L);
        order.verify(llm).resolveRoutedInvocation(null, AgentRole.RESEARCHER);
        verifyNoInteractions(recorder);
    }

    @Test
    void noModelDoesNotConsumeQuota() {
        when(llm.setupUserHint()).thenReturn("请配置模型");
        assertThat(service.analyze(42L, "测试标题", "内容")).isEqualTo("请配置模型");
        verifyNoInteractions(admission, recorder);
    }

    @Test
    void blankTitleDoesNotConsumeQuotaOrCreateUsage() {
        assertThat(service.analyze(42L, " ", "content")).contains("缺少");
        verifyNoInteractions(llm, admission, recorder);
    }

    @Test
    void successfulCallCapturesFinalUsageOnceAndKeepsRequestSeparateFromSession() {
        Model raw = model(Flux.just(response("第一段", new ChatUsage(10, 2, 4, 1, 1, 3, 0)),
                response("第二段", new ChatUsage(10, 4, 6, 1, 3, 3, 0)), response("", null)));
        assertThat(service.analyze(42L, "标题", "内容")).isEqualTo("第一段第二段");
        var command = recorded();
        assertThat(command.userId()).isEqualTo(42L);
        assertThat(command.requestId()).isNotBlank().isNotEqualTo(command.callId());
        assertThat(command.callId()).isNotBlank();
        assertThat(command.attemptCount()).isEqualTo(1);
        assertThat(command.failedAttemptCount()).isZero();
        assertThat(command.providerUsage()).isEqualTo(new LlmUsageRecorderPort.TokenUsage(10, 4, 6, 1, 3, 3));
        assertThat(command.status()).isEqualTo("COMPLETED");
        assertThat(command.inputText()).contains("标题", "内容", "快讯分析师");
        verify(raw).stream(any(), any(), any());
        verify(llm, never()).executeWithResilience(any(), any(), any());
    }

    @Test
    void missingUsageIsLeftForExplicitCharacterEstimate() {
        model(Flux.just(response("结果", null)));
        assertThat(service.analyze(42L, "标题", null)).isEqualTo("结果");
        assertThat(recorded().providerUsage()).isNull();
    }

    @Test
    void emptyOutputHasOwnOutcomeAndPreservesUsage() {
        model(Flux.just(response("  ", new ChatUsage(10, 0, 0))));
        assertThat(service.analyze(42L, "标题", "内容")).contains("暂无");
        var command = recorded();
        assertThat(command.status()).isEqualTo("EMPTY");
        assertThat(command.providerUsage()).isEqualTo(new LlmUsageRecorderPort.TokenUsage(10, 0, 0, 0, 0, 0));
    }

    @Test
    void failureAfterFirstDeltaIsNotRetriedByAnOuterLayer() {
        Model raw = model(Flux.concat(Flux.just(response("失败片段", null)), Flux.error(new IOException("cut"))));
        assertThat(service.analyze(42L, "标题", "内容")).isEqualTo("AI 解读暂不可用，请稍后重试。");
        var command = recorded();
        assertThat(command.status()).isEqualTo("FAILED");
        assertThat(command.outputText()).isEqualTo("失败片段");
        assertThat(command.attemptCount()).isEqualTo(1);
        assertThat(command.failedAttemptCount()).isEqualTo(1);
        verify(raw).stream(any(), any(), any());
    }

    @Test
    void failureBeforeResponseCanRecoverWithTwoAttemptsButOnlyOneUsageRow() {
        Model raw = model(Flux.empty());
        AtomicInteger calls = new AtomicInteger();
        when(raw.stream(any(), any(), any())).thenAnswer(invocation -> calls.incrementAndGet() == 1
                ? Flux.error(new IOException("before response"))
                : Flux.just(response("完整结果", new ChatUsage(10, 4, 0))));
        assertThat(service.analyze(42L, "标题", "内容")).isEqualTo("完整结果");
        var command = recorded();
        assertThat(command.status()).isEqualTo("COMPLETED");
        assertThat(command.attemptCount()).isEqualTo(2);
        assertThat(command.failedAttemptCount()).isEqualTo(1);
        verify(raw, times(2)).stream(any(), any(), any());
    }

    @Test
    void exhaustedRetryRecordsAllAttemptsOnce() {
        Model raw = model(Flux.error(new IOException("before response")));
        assertThat(service.analyze(42L, "标题", "内容")).contains("暂不可用");
        var command = recorded();
        assertThat(command.status()).isEqualTo("FAILED");
        assertThat(command.attemptCount()).isEqualTo(3);
        assertThat(command.failedAttemptCount()).isEqualTo(3);
        verify(raw, times(3)).stream(any(), any(), any());
    }

    @Test
    void usageStorageFailureDoesNotReplaceSuccessOrRetryModel() {
        Model raw = model(Flux.just(response("完整结果", null)));
        doThrow(new IllegalStateException("db offline")).when(recorder).recordRequestInvocation(any());
        assertThat(service.analyze(42L, "标题", "内容")).isEqualTo("完整结果");
        verify(raw).stream(any(), any(), any());
        assertThat(meters.get("agentinvest.llm.usage_record_failures").counter().count()).isEqualTo(1);
    }

    @Test
    void circuitBreakerRejectionDoesNotInventAnAttempt() {
        var circuits = CircuitBreakerRegistry.ofDefaults();
        circuits.circuitBreaker("fake-critical").transitionToOpenState();
        var raw = mock(Model.class);
        route(raw, circuits);
        assertThat(service.analyze(42L, "标题", "内容")).contains("暂不可用");
        assertThat(recorded().attemptCount()).isZero();
        verifyNoInteractions(raw);
    }

    private LlmUsageRecorderPort.RequestInvocationRecordCommand recorded() {
        var captor = ArgumentCaptor.forClass(LlmUsageRecorderPort.RequestInvocationRecordCommand.class);
        verify(recorder).recordRequestInvocation(captor.capture());
        return captor.getValue();
    }

    @Test
    @org.junit.jupiter.api.Timeout(5)
    void totalDeadlineCancelsContinuousOutputAndRecordsFailureWithoutRetry() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "newsTimeout", Duration.ofMillis(100));
        var cancelled = new AtomicInteger();
        Model raw = model(Flux.concat(Flux.just(response("片段", null)),
                Flux.interval(Duration.ofMillis(5)).map(index -> response("后续", null)))
                .doOnCancel(cancelled::incrementAndGet));
        assertThat(service.analyze(42L, "标题", "内容")).contains("暂不可用");
        assertThat(recorded().status()).isEqualTo("FAILED");
        assertThat(cancelled).hasValue(1);
        verify(raw).stream(any(), any(), any());
    }

    private Model model(Flux<ChatResponse> responses) {
        var raw = mock(Model.class);
        when(raw.stream(any(), any(), any())).thenReturn(responses);
        route(raw, CircuitBreakerRegistry.ofDefaults());
        return raw;
    }

    private void route(Model raw, CircuitBreakerRegistry circuits) {
        var retry = RetryConfig.custom().maxAttempts(3).waitDuration(Duration.ofMillis(1))
                .retryExceptions(IOException.class).build();
        var decorator = new LlmResilienceDecorator(circuits, RetryRegistry.of(retry),
                BulkheadRegistry.ofDefaults(), RateLimiterRegistry.ofDefaults());
        var model = new ResilientAgentScopeModel(raw, "fake", AgentRole.RESEARCHER, decorator,
                mock(LLMSmartRoutingService.class));
        when(llm.hasAvailableModel()).thenReturn(true);
        when(llm.resolveRoutedInvocation(null, AgentRole.RESEARCHER))
                .thenReturn(new LlmProviderPort.RoutedInvocation(model, "fake", "fake-model", false));
    }

    private ChatResponse response(String text, ChatUsage usage) {
        return ChatResponse.builder().content(List.of(TextBlock.builder().text(text).build())).usage(usage).build();
    }
}
