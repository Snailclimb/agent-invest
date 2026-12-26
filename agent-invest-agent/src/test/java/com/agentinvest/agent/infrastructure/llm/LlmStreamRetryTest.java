package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentRole;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LlmStreamRetryTest {
    @Test
    void explicitInvocationTraceIsPreservedAcrossRetry() {
        var trace = new com.agentinvest.agent.core.model.LlmInvocationTrace();
        var attempts = new AtomicInteger();
        var result = decorator().decorateFlux("test", AgentRole.RESEARCHER, () ->
                        attempts.incrementAndGet() == 1
                                ? Flux.error(new IOException("before response")) : Flux.just("answer"))
                .contextWrite(context -> context.put(com.agentinvest.agent.core.model.LlmInvocationTrace.class, trace))
                .collectList().block();

        assertThat(result).containsExactly("answer");
        assertThat(trace.attempts()).isEqualTo(2);
        assertThat(trace.failedAttempts()).isEqualTo(1);
    }

    static LlmResilienceDecorator decorator() {
        return new LlmResilienceDecorator(CircuitBreakerRegistry.ofDefaults(),
                RetryRegistry.of(RetryConfig.custom().maxAttempts(3).waitDuration(Duration.ofMillis(5))
                        .retryExceptions(IOException.class, java.util.concurrent.TimeoutException.class).build()),
                BulkheadRegistry.ofDefaults(), RateLimiterRegistry.ofDefaults());
    }

    @Test
    void errorAfterFirstResponseMustNotAppendAnotherAttempt() {
        var attempts = new AtomicInteger();
        List<String> chunks = new ArrayList<>();
        var stream = decorator().decorateFlux("test", AgentRole.RESEARCHER, () ->
                attempts.incrementAndGet() == 1
                        ? Flux.concat(Flux.just("partial"), Flux.error(new IOException("interrupted")))
                        : Flux.just("second-answer"));
        assertThatThrownBy(() -> stream.doOnNext(chunks::add).blockLast()).hasRootCauseInstanceOf(IOException.class);
        assertThat(attempts).hasValue(1);
        assertThat(chunks).containsExactly("partial");
    }

    @Test
    void preResponseIOExceptionCanRecoverAndIndependentSubscriptionsGetTheirOwnState() {
        var attempts = new AtomicInteger();
        Flux<String> stream = decorator().decorateFlux("test", AgentRole.RESEARCHER, () ->
                attempts.incrementAndGet() % 2 == 1 ? Flux.error(new IOException("before response")) : Flux.just("answer"));
        assertThat(stream.collectList().block()).containsExactly("answer");
        assertThat(stream.collectList().block()).containsExactly("answer");
        assertThat(attempts).hasValue(4);
    }

    @Test
    void retryLimitAndNonRetryableErrorsAreRespected() {
        var attempts = new AtomicInteger();
        assertThatThrownBy(() -> decorator().decorateFlux("test", AgentRole.RESEARCHER, () -> {
            attempts.incrementAndGet(); return Flux.error(new IOException("unavailable"));
        }).blockLast()).hasRootCauseInstanceOf(IOException.class);
        assertThat(attempts).hasValue(3);
        attempts.set(0);
        assertThatThrownBy(() -> decorator().decorateFlux("test", AgentRole.RESEARCHER, () -> {
            attempts.incrementAndGet(); return Flux.error(new IllegalArgumentException("bad input"));
        }).blockLast()).isInstanceOf(IllegalArgumentException.class);
        assertThat(attempts).hasValue(1);
    }

    @Test
    void oneSubscriptionHavingOutputDoesNotDisableAnotherSubscriptionsPreOutputRetry() {
        var attempts = new AtomicInteger();
        var first = reactor.core.publisher.Sinks.<String>many().unicast().onBackpressureBuffer();
        var decorated = decorator().decorateFlux("test", AgentRole.RESEARCHER, () -> switch (attempts.incrementAndGet()) {
            case 1 -> first.asFlux();
            case 2 -> Flux.error(new IOException("other call"));
            default -> Flux.just("second succeeds");
        });
        var subscription = decorated.subscribe();
        first.tryEmitNext("first is streaming");
        assertThat(decorated.collectList().block()).containsExactly("second succeeds");
        subscription.dispose();
        assertThat(attempts).hasValue(3);
    }

    @Test
    void cancellationDuringBackoffDoesNotResubscribe() throws Exception {
        var attempts = new AtomicInteger();
        var registry = RetryRegistry.of(RetryConfig.custom().waitDuration(Duration.ofSeconds(1)).build());
        var decorator = new LlmResilienceDecorator(CircuitBreakerRegistry.ofDefaults(), registry,
                BulkheadRegistry.ofDefaults(), RateLimiterRegistry.ofDefaults());
        var subscription = decorator.decorateFlux("test", AgentRole.RESEARCHER, () -> {
            attempts.incrementAndGet(); return Flux.error(new IOException("retry later"));
        }).subscribe();
        subscription.dispose();
        Thread.sleep(1100);
        assertThat(attempts).hasValue(1);
    }
}
