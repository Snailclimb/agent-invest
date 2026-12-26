package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand;
import com.agentinvest.agent.infrastructure.agentscope.ObservedAnalysisModel;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ObservedAnalysisModelTest {
    private final LlmUsageRecorderPort recorder = mock(LlmUsageRecorderPort.class);
    private final Model raw = mock(Model.class);
    private final AnalysisContext context = AnalysisContext.builder().userId(7L).sessionId("session").build();

    @Test
    void snapshotCapturesGenerationOverridesWithoutConnectionCredentials() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.just(response(10, 2)));
        var options = io.agentscope.core.model.GenerateOptions.builder().temperature(0.2).maxTokens(321)
                .apiKey("private-credential").baseUrl("https://user:secret@example.com")
                .additionalHeaders(java.util.Map.of("Authorization", "Bearer private-header")).build();
        observe(raw).stream(List.of(), null, options).blockLast();
        String snapshot = context.getExecutionAudit().snapshot(context).toString();
        assertThat(snapshot).contains("temperature=0.2", "maxTokens=321")
                .doesNotContain("private-credential", "private-header", "example.com", "user:secret");
    }

    @Test
    void resubscriptionCreatesDistinctCallsButUsageChunksAreNotSummed() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.just(
                detailedResponse(10, 1, 4, 2, 1, 3), detailedResponse(10, 5, 6, 2, 4, 3),
                ChatResponse.builder().content(List.of()).build()));
        var flux = observe(raw).stream(List.of(), null, null);
        flux.blockLast();
        flux.blockLast();
        var rows = rows(2);
        assertThat(rows.getFirst().callId()).isNotEqualTo(rows.getLast().callId());
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.attemptCount()).isEqualTo(1);
            assertThat(row.failedAttemptCount()).isZero();
            assertThat(row.providerUsage()).isEqualTo(new LlmUsageRecorderPort.TokenUsage(10, 5, 6, 2, 4, 3));
            assertThat(row.sessionId()).isEqualTo("session");
            assertThat(row.userId()).isEqualTo(7);
        });
    }

    @Test
    void retryRecoveryRecordsOneLogicalCallIncludingFailedAttempt() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.error(new IOException("temporary")),
                Flux.just(detailedResponse(10, 20, 6, 2, 15, 3)));
        observe(resilient()).stream(List.of(), null, null).blockLast();
        var row = rows(1).getFirst();
        assertThat(row.status()).isEqualTo("COMPLETED");
        assertThat(row.attemptCount()).isEqualTo(2);
        assertThat(row.failedAttemptCount()).isEqualTo(1);
        assertThat(row.providerUsage()).isEqualTo(new LlmUsageRecorderPort.TokenUsage(10, 20, 6, 2, 15, 3));
        verify(raw, times(2)).stream(any(), any(), any());
    }

    @Test
    void failedStreamDoesNotRetryAfterUsageOrTextAndStoresOnlyErrorType() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.concat(Flux.just(response(2, 1)),
                Flux.error(new IOException("credential-private-body"))));
        assertThatThrownBy(() -> observe(resilient()).stream(List.of(), null, null).blockLast())
                .hasRootCauseInstanceOf(IOException.class);
        var row = rows(1).getFirst();
        assertThat(row.status()).isEqualTo("FAILED");
        assertThat(row.errorType()).isEqualTo("IOException");
        assertThat(row.attemptCount()).isEqualTo(1);
        assertThat(row.failedAttemptCount()).isEqualTo(1);
    }

    @Test
    void cancelStopsUpstreamBeforeRecordingAndNeverReportsCompletion() {
        var cancelled = new AtomicInteger();
        when(raw.stream(any(), any(), any())).thenReturn(Flux.concat(
                Flux.just(detailedResponse(10, 5, 6, 2, 4, 3)),
                Flux.<ChatResponse>never()).doOnCancel(cancelled::incrementAndGet));
        doAnswer(invocation -> {
            assertThat(cancelled).hasValue(1);
            return null;
        }).when(recorder).recordModelInvocation(any());
        var subscription = observe(resilient()).stream(List.of(), null, null).subscribe();
        subscription.dispose();
        subscription.dispose();
        var row = rows(1).getFirst();
        assertThat(row.status()).isEqualTo("CANCELLED");
        assertThat(row.providerUsage()).isEqualTo(new LlmUsageRecorderPort.TokenUsage(10, 5, 6, 2, 4, 3));
        assertThat(row.attemptCount()).isEqualTo(1);
        assertThat(row.failedAttemptCount()).isZero();
    }

    @Test
    void budgetRejectionHasZeroProviderAttemptsAndDoesNotInvokeRawModel() {
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(5), 1, 5);
        budget.reserveModelCall();
        context.setExecutionBudget(budget);
        assertThatThrownBy(() -> observe(resilient()).stream(List.of(), null, null).blockLast())
                .isInstanceOf(com.agentinvest.agent.core.model.AnalysisBudgetException.class);
        var row = rows(1).getFirst();
        assertThat(row.attemptCount()).isZero();
        assertThat(row.status()).isEqualTo("FAILED");
        verify(raw, never()).stream(any(), any(), any());
    }

    @Test
    void bareModelBudgetIsReservedExactlyOnce() {
        context.setExecutionBudget(new AnalysisExecutionBudget(Duration.ofSeconds(5), 1, 5));
        when(raw.stream(any(), any(), any())).thenReturn(Flux.just(response(2, 1)));
        observe(raw).stream(List.of(), null, null).blockLast();
        assertThat(context.getExecutionBudget().snapshot().modelCalls()).isEqualTo(1);
        assertThat(rows(1).getFirst().attemptCount()).isEqualTo(1);
    }

    @Test
    void usageStorageFailureCannotFailOutputOrCauseAnotherModelRequest() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.just(response(2, 1)));
        doThrow(new IllegalStateException("db down")).when(recorder).recordModelInvocation(any());
        assertThat(observe(resilient()).stream(List.of(), null, null).collectList().block()).hasSize(1);
        verify(raw).stream(any(), any(), any());
        rows(1);
    }

    private Model observe(Model model) {
        return new ObservedAnalysisModel(new RoutedInvocation(model, "openai", "test", false), context,
                AgentRole.RESEARCHER, LlmUsageRecorderPort.InvocationKind.STOCK_ANALYSIS, recorder);
    }

    private Model resilient() {
        var retry = RetryConfig.custom().maxAttempts(3).waitDuration(Duration.ofMillis(1))
                .retryExceptions(IOException.class).build();
        var decorator = new LlmResilienceDecorator(CircuitBreakerRegistry.ofDefaults(), RetryRegistry.of(retry),
                BulkheadRegistry.ofDefaults(), RateLimiterRegistry.ofDefaults());
        return new ResilientAgentScopeModel(raw, "openai", AgentRole.RESEARCHER, decorator, mock(LLMSmartRoutingService.class));
    }

    private ChatResponse response(int input, int output) {
        return ChatResponse.builder().content(List.of(TextBlock.builder().text("result").build()))
                .usage(ChatUsage.builder().inputTokens(input).outputTokens(output).build()).build();
    }

    private ChatResponse detailedResponse(int input, int output, int cached, int created, int reasoning, int tool) {
        return ChatResponse.builder().content(List.of(TextBlock.builder().text("result").build()))
                .usage(new ChatUsage(input, output, cached, created, reasoning, tool, 0)).build();
    }

    private List<ModelInvocationRecordCommand> rows(int count) {
        var captor = ArgumentCaptor.forClass(ModelInvocationRecordCommand.class);
        verify(recorder, times(count)).recordModelInvocation(captor.capture());
        verify(recorder, never()).record(any());
        verify(recorder, never()).recordDirectInvocation(any());
        return captor.getAllValues();
    }
}
