package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Runs supplemental agents under one bounded phase deadline. */
@Slf4j
@Component
public class SupplementalAgentRunner {

    private static final Duration TERMINATION_GRACE = Duration.ofSeconds(1);

    private final SupplementalAgentProperties properties;
    private final ExecutionEventPublisher eventPublisher;
    private final MeterRegistry meterRegistry;

    public SupplementalAgentRunner(
            SupplementalAgentProperties properties,
            ExecutionEventPublisher eventPublisher,
            MeterRegistry meterRegistry) {
        this.properties = properties;
        this.eventPublisher = eventPublisher;
        this.meterRegistry = meterRegistry;
    }

    /** Executes all requested roles and returns a stable outcome for each role. */
    public RunResult run(
            String strategy,
            AnalysisContext context,
            List<AgentRole> roles,
            Consumer<AgentRole> task) {
        if (roles == null || roles.isEmpty()) {
            return new RunResult(Map.of());
        }

        String strategyTag = normalizeStrategy(strategy);
        long startedAt = System.nanoTime();
        Semaphore permits = new Semaphore(properties.getMaxConcurrency());
        ExecutorService executor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("supplemental-agent-", 0).factory());
        List<Future<AgentRole>> futures = new ArrayList<>();
        Map<AgentRole, Outcome> outcomes = new LinkedHashMap<>();
        boolean callerInterrupted = false;

        try {
            List<Callable<AgentRole>> callables = roles.stream()
                    .map(role -> callable(role, permits, task))
                    .toList();
            futures = executor.invokeAll(
                    callables,
                    properties.getTimeout().toMillis(),
                    TimeUnit.MILLISECONDS);
            resolveOutcomes(strategyTag, context, roles, futures, outcomes);
        } catch (InterruptedException exception) {
            callerInterrupted = true;
            cancelAll(futures);
            markInterruptedRoles(strategyTag, context, roles, outcomes);
        } finally {
            executor.shutdownNow();
            callerInterrupted |= awaitTermination(executor);
        }

        String phaseOutcome = phaseOutcome(outcomes);
        Timer.builder("agentinvest.analysis.phase.duration")
                .tag("strategy", strategyTag)
                .tag("phase", "supplemental")
                .tag("outcome", phaseOutcome)
                .register(meterRegistry)
                .record(Duration.ofNanos(System.nanoTime() - startedAt));

        if (callerInterrupted) {
            Thread.currentThread().interrupt();
        }
        return new RunResult(Map.copyOf(outcomes));
    }

    private Callable<AgentRole> callable(
            AgentRole role, Semaphore permits, Consumer<AgentRole> task) {
        return () -> {
            boolean acquired = false;
            try {
                permits.acquire();
                acquired = true;
                task.accept(role);
                return role;
            } finally {
                if (acquired) {
                    permits.release();
                }
            }
        };
    }

    private void resolveOutcomes(
            String strategy,
            AnalysisContext context,
            List<AgentRole> roles,
            List<Future<AgentRole>> futures,
            Map<AgentRole, Outcome> outcomes) {
        for (int index = 0; index < roles.size(); index++) {
            AgentRole role = roles.get(index);
            Future<AgentRole> future = futures.get(index);
            if (future.isCancelled()) {
                markTimeout(strategy, context, role, outcomes);
                continue;
            }
            try {
                future.get();
                Outcome outcome = completedOutcome(context, role);
                outcomes.put(role, outcome);
                recordTask(strategy, role, outcome);
            } catch (ExecutionException exception) {
                Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                markFailure(strategy, context, role, cause, outcomes);
            } catch (InterruptedException exception) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                markInterrupted(strategy, context, role, outcomes);
            }
        }
    }

    private Outcome completedOutcome(AnalysisContext context, AgentRole role) {
        AnalysisContext.ExecutionTraceNode trace = context.getExecutionTrace().get(role);
        return trace != null && "COMPLETED".equals(trace.getStatus())
                ? Outcome.SUCCESS
                : Outcome.FAILURE;
    }

    private void markTimeout(
            String strategy,
            AnalysisContext context,
            AgentRole role,
            Map<AgentRole, Outcome> outcomes) {
        String message = "Supplemental analysis timed out after " + properties.getTimeout();
        context.markAgentTimedOut(role, message);
        eventPublisher.publishAgentError(role, new TimeoutException(message));
        outcomes.put(role, Outcome.TIMEOUT);
        recordTask(strategy, role, Outcome.TIMEOUT);
        log.warn("supplemental_agent_timeout strategy={} sessionId={} role={}",
                strategy, context.getSessionId(), role.getCode());
    }

    private void markFailure(
            String strategy,
            AnalysisContext context,
            AgentRole role,
            Throwable error,
            Map<AgentRole, Outcome> outcomes) {
        String message = error.getMessage() == null ? "Supplemental analysis failed" : error.getMessage();
        context.markAgentFailed(role, message);
        eventPublisher.publishAgentError(role, error);
        outcomes.put(role, Outcome.FAILURE);
        recordTask(strategy, role, Outcome.FAILURE);
        log.warn("supplemental_agent_failed strategy={} sessionId={} role={} message={}",
                strategy, context.getSessionId(), role.getCode(), message, error);
    }

    private void markInterrupted(
            String strategy,
            AnalysisContext context,
            AgentRole role,
            Map<AgentRole, Outcome> outcomes) {
        String message = "Supplemental analysis interrupted";
        context.markAgentFailed(role, message);
        eventPublisher.publishAgentError(role, new InterruptedException(message));
        outcomes.put(role, Outcome.INTERRUPTED);
        recordTask(strategy, role, Outcome.INTERRUPTED);
    }

    private void markInterruptedRoles(
            String strategy,
            AnalysisContext context,
            List<AgentRole> roles,
            Map<AgentRole, Outcome> outcomes) {
        for (AgentRole role : roles) {
            if (!outcomes.containsKey(role)) {
                markInterrupted(strategy, context, role, outcomes);
            }
        }
    }

    private void recordTask(String strategy, AgentRole role, Outcome outcome) {
        meterRegistry.counter(
                "agentinvest.analysis.supplemental.tasks",
                "strategy", strategy,
                "role", role.getCode(),
                "outcome", outcome.metricValue()).increment();
    }

    private String phaseOutcome(Map<AgentRole, Outcome> outcomes) {
        if (outcomes.containsValue(Outcome.INTERRUPTED)) {
            return Outcome.INTERRUPTED.metricValue();
        }
        if (outcomes.containsValue(Outcome.TIMEOUT)) {
            return Outcome.TIMEOUT.metricValue();
        }
        if (outcomes.containsValue(Outcome.FAILURE)) {
            return Outcome.FAILURE.metricValue();
        }
        return Outcome.SUCCESS.metricValue();
    }

    private String normalizeStrategy(String strategy) {
        if (strategy == null || strategy.isBlank()) {
            return "unknown";
        }
        return strategy.trim().toLowerCase(Locale.ROOT);
    }

    private void cancelAll(List<Future<AgentRole>> futures) {
        futures.forEach(future -> future.cancel(true));
    }

    private boolean awaitTermination(ExecutorService executor) {
        try {
            if (!executor.awaitTermination(TERMINATION_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("supplemental_executor_termination_timeout");
            }
            return false;
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            return true;
        }
    }

    public enum Outcome {
        SUCCESS("success"),
        TIMEOUT("timeout"),
        INTERRUPTED("interrupted"),
        FAILURE("failure");

        private final String metricValue;

        Outcome(String metricValue) {
            this.metricValue = metricValue;
        }

        String metricValue() {
            return metricValue;
        }
    }

    public record RunResult(Map<AgentRole, Outcome> outcomes) {
        public RunResult {
            outcomes = outcomes == null ? null : Map.copyOf(outcomes);
        }
    }
}
