package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.LlmInvocationTrace;
import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import com.agentinvest.agent.core.model.AnalysisBudgetException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.ConfigurationNotFoundException;
import io.github.resilience4j.decorators.Decorators;
import io.github.resilience4j.reactor.bulkhead.operator.BulkheadOperator;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import io.github.resilience4j.reactor.ratelimiter.operator.RateLimiterOperator;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Resilience4j 弹性保护装饰器。
 * 封装熔断、重试、隔离仓、限流的解析与装饰逻辑，供 {@link LLMProviderManager} 委托调用。
 */
@Slf4j
@Component
public class LlmResilienceDecorator {

    @Value("${app.llm.default-provider:deepseek}")
    private String defaultProvider;

    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final RetryRegistry retryRegistry;
    private final BulkheadRegistry bulkheadRegistry;
    private final RateLimiterRegistry rateLimiterRegistry;

    public LlmResilienceDecorator(
            CircuitBreakerRegistry circuitBreakerRegistry,
            RetryRegistry retryRegistry,
            BulkheadRegistry bulkheadRegistry,
            RateLimiterRegistry rateLimiterRegistry
    ) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.retryRegistry = retryRegistry;
        this.bulkheadRegistry = bulkheadRegistry;
        this.rateLimiterRegistry = rateLimiterRegistry;
    }

    /**
     * 执行 LLM 调用，带分级熔断保护
     */
    public <T> T executeWithResilience(String providerId, AgentRole role, Supplier<T> supplier) {
        String instanceName = (providerId != null && !providerId.isBlank()) ? providerId : defaultProvider;
        boolean isCritical = isCriticalRole(role);

        String circuitBreakerInstance = isCritical ? instanceName + "-critical" : instanceName;
        String configName = isCritical ? "llm-critical" : "llm-normal";

        CircuitBreaker circuitBreaker = resolveCircuitBreaker(circuitBreakerInstance, configName);
        Retry retry = resolveRetry(instanceName, configName);
        Bulkhead bulkhead = resolveBulkhead(instanceName, configName);
        RateLimiter rateLimiter = resolveRateLimiter(instanceName);

        log.debug("llm_resilience_config providerId={} role={} isCritical={} circuitBreaker={}",
                instanceName, role != null ? role.getCode() : "null", isCritical, circuitBreakerInstance);

        // 自外向内：Retry → CircuitBreaker → RateLimiter → Bulkhead → Supplier
        // 使每次重试经过限流与熔断统计，避免「一次 permit、多次实际请求」
        return Decorators.ofSupplier(supplier)
                .withBulkhead(bulkhead)
                .withRateLimiter(rateLimiter)
                .withCircuitBreaker(circuitBreaker)
                .withRetry(retry)
                .get();
    }

    public <T> Flux<T> decorateFlux(String providerId, AgentRole role, Supplier<Flux<T>> supplier) {
        return decorateFlux(providerId, role, supplier, null);
    }

    public <T> Flux<T> decorateFlux(String providerId, AgentRole role, Supplier<Flux<T>> supplier,
                                   AnalysisExecutionBudget budget) {
        String instanceName = (providerId != null && !providerId.isBlank()) ? providerId : defaultProvider;
        boolean isCritical = isCriticalRole(role);

        String circuitBreakerInstance = isCritical ? instanceName + "-critical" : instanceName;
        String configName = isCritical ? "llm-critical" : "llm-normal";

        CircuitBreaker circuitBreaker = resolveCircuitBreaker(circuitBreakerInstance, configName);
        Retry retry = resolveRetry(instanceName, configName);
        Bulkhead bulkhead = resolveBulkhead(instanceName, configName);
        RateLimiter rateLimiter = resolveRateLimiter(instanceName);

        return Flux.deferContextual(context -> {
            // 每个订阅是一轮逻辑调用。任意响应（包括思考、工具片段及元数据）都关闭透明重试窗口。
            AtomicBoolean responseSeen = new AtomicBoolean();
            LlmInvocationTrace trace = context.<LlmInvocationTrace>getOrEmpty(LlmInvocationTrace.class)
                    .orElseGet(LlmInvocationTrace::new);
            String callId = trace.callId();
            Retry.AsyncContext<T> retryContext = retry.asyncContext();
            Flux<T> attempt = Flux.defer(() -> {
                        int currentAttempt = trace.startAttempt();
                        log.info("llm_stream_attempt_start callId={} provider={} role={} attempt={}",
                                callId, instanceName, role, currentAttempt);
                        return Flux.defer(supplier).doOnError(error -> trace.failAttempt()).doFinally(signal ->
                                log.info("llm_stream_attempt_end callId={} provider={} role={} attempt={} outcome={} usageCompleteness={}",
                                        callId, instanceName, role, currentAttempt, signal,
                                        signal == SignalType.ON_COMPLETE ? "SEE_PROVIDER_USAGE" : "UNKNOWN"));
                    })
                    .transformDeferred(BulkheadOperator.of(bulkhead))
                    .transformDeferred(RateLimiterOperator.of(rateLimiter))
                    .transformDeferred(CircuitBreakerOperator.of(circuitBreaker));
            return Flux.defer(() -> {
                        // 先预占再尝试韧性准入；拒绝不退款，预算拒绝不污染 Provider 熔断统计。
                        if (budget != null) budget.reserveModelCall();
                        return attempt;
                    })
                    .doOnNext(response -> responseSeen.set(true))
                    .retryWhen(reactor.util.retry.Retry.from(signals -> signals.concatMap(signal -> {
                        Throwable error = signal.failure();
                        if (responseSeen.get() || error instanceof AnalysisBudgetException || error instanceof Error
                                || error instanceof CancellationException
                                || error instanceof InterruptedException) {
                            return Mono.error(error);
                        }
                        long delay = retryContext.onError(error);
                        return delay < 0 ? Mono.error(error) : Mono.delay(Duration.ofMillis(delay));
                    })))
                    .doOnComplete(retryContext::onComplete);
        });
    }

    private boolean isCriticalRole(AgentRole role) {
        if (role == null) {
            return false;
        }
        return role == AgentRole.RESEARCHER || role == AgentRole.PORTFOLIO_MANAGER;
    }

    /**
     * 检查熔断器状态
     */
    public boolean isCircuitBreakerOpen(String providerId) {
        try {
            CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(providerId);
            return cb.getState() == CircuitBreaker.State.OPEN;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /**
     * 获取熔断器指标
     */
    public CircuitBreakerMetrics getCircuitBreakerMetrics(String providerId) {
        try {
            CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(providerId);
            CircuitBreaker.Metrics metrics = cb.getMetrics();
            return new CircuitBreakerMetrics(
                    cb.getState().name(),
                    metrics.getFailureRate(),
                    metrics.getSlowCallRate(),
                    metrics.getNumberOfSuccessfulCalls(),
                    metrics.getNumberOfFailedCalls()
            );
        } catch (RuntimeException ex) {
            return null;
        }
    }

    public record CircuitBreakerMetrics(
            String state,
            float failureRate,
            float slowCallRate,
            int successfulCalls,
            int failedCalls
    ) {}

    private CircuitBreaker resolveCircuitBreaker(String instanceName, String configName) {
        return resolveWithFallback(instanceName, configName,
                circuitBreakerRegistry::circuitBreaker, circuitBreakerRegistry::circuitBreaker);
    }

    private Retry resolveRetry(String instanceName, String configName) {
        return resolveWithFallback(instanceName, configName,
                retryRegistry::retry, retryRegistry::retry);
    }

    private Bulkhead resolveBulkhead(String instanceName, String configName) {
        return resolveWithFallback(instanceName, configName,
                bulkheadRegistry::bulkhead, bulkheadRegistry::bulkhead);
    }

    private RateLimiter resolveRateLimiter(String instanceName) {
        return resolveWithFallback(instanceName, "llm-default",
                rateLimiterRegistry::rateLimiter, rateLimiterRegistry::rateLimiter);
    }

    private <T> T resolveWithFallback(String instanceName, String configName,
                                      BiFunction<String, String, T> withConfig,
                                      Function<String, T> withoutConfig) {
        try {
            return withConfig.apply(instanceName, configName);
        } catch (ConfigurationNotFoundException e) {
            try {
                return withConfig.apply(instanceName, "llm-default");
            } catch (ConfigurationNotFoundException e2) {
                return withoutConfig.apply(instanceName);
            }
        }
    }
}
