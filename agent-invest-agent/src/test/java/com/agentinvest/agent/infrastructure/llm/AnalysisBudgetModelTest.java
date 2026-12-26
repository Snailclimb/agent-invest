package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisBudgetException;
import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import com.agentinvest.agent.core.model.LlmInvocationTrace;
import com.agentinvest.agent.infrastructure.agentscope.AnalysisBudgetModel;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.Model;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AnalysisBudgetModelTest {
    private final Model raw = mock(Model.class);
    private final LLMSmartRoutingService routing = mock(LLMSmartRoutingService.class);
    private final CircuitBreakerRegistry breakers = CircuitBreakerRegistry.ofDefaults();
    private final BulkheadRegistry bulkheads = BulkheadRegistry.of(BulkheadConfig.custom().maxConcurrentCalls(1).build());

    private Model model() {
        var retries = RetryRegistry.of(io.github.resilience4j.retry.RetryConfig.custom()
                .retryOnException(new LlmRetryExceptionPredicate()).build());
        var resilience = new LlmResilienceDecorator(breakers, retries, bulkheads,
                RateLimiterRegistry.ofDefaults());
        return new ResilientAgentScopeModel(raw, "test", AgentRole.TECHNICAL_ANALYST, resilience, routing);
    }

    @Test
    void bindingBudgetDoesNotMutateSharedProviderOrOtherUserBudget() {
        when(raw.stream(any(), any(), any())).thenReturn(Flux.just(ChatResponse.builder().content(java.util.List.of()).build()));
        Model shared = model();
        var first = new AnalysisExecutionBudget(Duration.ofSeconds(10), 1, 1);
        var second = new AnalysisExecutionBudget(Duration.ofSeconds(10), 1, 1);
        Model firstModel = AnalysisBudgetModel.bind(shared, first);
        firstModel.stream(null, null, null).blockLast();
        assertThatThrownBy(() -> firstModel.stream(null, null, null).blockLast()).isInstanceOf(AnalysisBudgetException.class);
        AnalysisBudgetModel.bind(shared, second).stream(null, null, null).blockLast();
        shared.stream(null, null, null).blockLast();
        verify(raw, times(3)).stream(any(), any(), any());
        assertThat(second.failureReason()).isNull();
        assertThat(second.snapshot().modelCalls()).isEqualTo(1);
        verify(routing, never()).recordFailure(any());
        assertThat(breakers.circuitBreaker("test").getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void bulkheadRejectionConsumesReservationButDoesNotInventProviderAttempt() {
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(10), 1, 1);
        var trace = new LlmInvocationTrace();
        var gate = bulkheads.bulkhead("test");
        assertThat(gate.tryAcquirePermission()).isTrue();
        try {
            assertThatThrownBy(() -> AnalysisBudgetModel.bind(model(), budget).stream(null, null, null)
                    .contextWrite(context -> context.put(LlmInvocationTrace.class, trace)).blockLast())
                    .isInstanceOf(io.github.resilience4j.bulkhead.BulkheadFullException.class);
            verify(raw, never()).stream(any(), any(), any());
            assertThat(trace.attempts()).isZero();
            assertThat(budget.snapshot().modelCalls()).isEqualTo(1);
        } finally {
            gate.releasePermission();
        }
    }
}
