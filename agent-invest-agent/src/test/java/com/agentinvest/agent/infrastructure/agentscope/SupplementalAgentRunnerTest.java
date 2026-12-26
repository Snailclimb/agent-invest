package com.agentinvest.agent.infrastructure.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.mock;

import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SupplementalAgentRunnerTest {

    @Test
    void run_executesTwoRolesConcurrentlyWithinOnePhaseDeadline() {
        SupplementalAgentRunner runner = runner(2, Duration.ofSeconds(2));
        AnalysisContext context = context("parallel");
        CyclicBarrier startedTogether = new CyclicBarrier(2);

        long startedAt = System.nanoTime();
        SupplementalAgentRunner.RunResult result = runner.run(
                "pipeline",
                context,
                List.of(AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST),
                role -> {
                    context.markAgentRunning(role);
                    awaitBarrier(startedTogether);
                    sleep(Duration.ofMillis(300));
                    context.markAgentCompleted(role, AgentOutput.success(role, "ok", "thesis"));
                });
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();

        assertThat(elapsedMillis).isLessThan(450L);
        assertThat(result.outcomes().values()).containsOnly(
                SupplementalAgentRunner.Outcome.SUCCESS,
                SupplementalAgentRunner.Outcome.SUCCESS);
    }

    @Test
    void run_respectsSerialFallbackWhenMaxConcurrencyIsOne() {
        SupplementalAgentRunner runner = runner(1, Duration.ofSeconds(2));
        AnalysisContext context = context("serial");
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();

        runner.run(
                "pipeline",
                context,
                List.of(AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST),
                role -> {
                    int current = active.incrementAndGet();
                    maxActive.accumulateAndGet(current, Math::max);
                    sleep(Duration.ofMillis(40));
                    active.decrementAndGet();
                    context.markAgentCompleted(role, AgentOutput.success(role, "ok", "thesis"));
                });

        assertThat(maxActive).hasValue(1);
    }

    @Test
    void run_interruptsTimedOutTaskBeforeReturningAndKeepsSuccessfulSibling() {
        SupplementalAgentRunner runner = runner(2, Duration.ofMillis(80));
        AnalysisContext context = context("timeout");
        AtomicBoolean interrupted = new AtomicBoolean();
        CountDownLatch blockingTaskStarted = new CountDownLatch(1);

        SupplementalAgentRunner.RunResult result = runner.run(
                "pipeline",
                context,
                List.of(AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST),
                role -> {
                    context.markAgentRunning(role);
                    if (role == AgentRole.TECHNICAL_ANALYST) {
                        blockingTaskStarted.countDown();
                        try {
                            new CountDownLatch(1).await();
                        } catch (InterruptedException exception) {
                            interrupted.set(true);
                            Thread.currentThread().interrupt();
                        }
                        return;
                    }
                    awaitLatch(blockingTaskStarted);
                    context.markAgentCompleted(role, AgentOutput.success(role, "ok", "thesis"));
                });

        assertThat(interrupted).isTrue();
        assertThat(result.outcomes().get(AgentRole.TECHNICAL_ANALYST))
                .isEqualTo(SupplementalAgentRunner.Outcome.TIMEOUT);
        assertThat(result.outcomes().get(AgentRole.SENTIMENT_ANALYST))
                .isEqualTo(SupplementalAgentRunner.Outcome.SUCCESS);
        assertThat(context.getExecutionTrace().get(AgentRole.TECHNICAL_ANALYST).getStatus())
                .isEqualTo("FAILED");
        assertThat(context.getExecutionTrace().get(AgentRole.SENTIMENT_ANALYST).getStatus())
                .isEqualTo("COMPLETED");
    }

    @Test
    void run_marksThrownTaskAsFailureWithoutDiscardingOtherResult() {
        SupplementalAgentRunner runner = runner(2, Duration.ofSeconds(1));
        AnalysisContext context = context("failure");

        SupplementalAgentRunner.RunResult result = runner.run(
                "debate",
                context,
                List.of(AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST),
                role -> {
                    if (role == AgentRole.TECHNICAL_ANALYST) {
                        throw new IllegalStateException("provider failed");
                    }
                    context.markAgentCompleted(role, AgentOutput.success(role, "ok", "thesis"));
                });

        assertThat(result.outcomes().get(AgentRole.TECHNICAL_ANALYST))
                .isEqualTo(SupplementalAgentRunner.Outcome.FAILURE);
        assertThat(result.outcomes().get(AgentRole.SENTIMENT_ANALYST))
                .isEqualTo(SupplementalAgentRunner.Outcome.SUCCESS);
    }

    @Test
    void run_marksBothRolesAsTimedOutAndInterruptsBothTasks() {
        SupplementalAgentRunner runner = runner(2, Duration.ofMillis(80));
        AnalysisContext context = context("both-timeout");
        CountDownLatch tasksStarted = new CountDownLatch(2);
        AtomicInteger interruptedTasks = new AtomicInteger();

        SupplementalAgentRunner.RunResult result = runner.run(
                "debate",
                context,
                List.of(AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST),
                role -> {
                    tasksStarted.countDown();
                    awaitLatch(tasksStarted);
                    try {
                        new CountDownLatch(1).await();
                    } catch (InterruptedException exception) {
                        interruptedTasks.incrementAndGet();
                        Thread.currentThread().interrupt();
                    }
                });

        assertThat(interruptedTasks).hasValue(2);
        assertThat(result.outcomes()).containsOnly(
                entry(AgentRole.TECHNICAL_ANALYST, SupplementalAgentRunner.Outcome.TIMEOUT),
                entry(AgentRole.SENTIMENT_ANALYST, SupplementalAgentRunner.Outcome.TIMEOUT));
    }

    @Test
    void run_propagatesCallerInterruptAfterCancellingTasks() throws Exception {
        SupplementalAgentRunner runner = runner(2, Duration.ofSeconds(5));
        AnalysisContext context = context("caller-interrupted");
        CountDownLatch tasksStarted = new CountDownLatch(2);
        CountDownLatch tasksInterrupted = new CountDownLatch(2);
        AtomicReference<SupplementalAgentRunner.RunResult> resultRef = new AtomicReference<>();
        AtomicBoolean callerInterruptRestored = new AtomicBoolean();

        Thread caller = Thread.ofVirtual().start(() -> {
            resultRef.set(runner.run(
                    "pipeline",
                    context,
                    List.of(AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST),
                    role -> {
                        tasksStarted.countDown();
                        try {
                            new CountDownLatch(1).await();
                        } catch (InterruptedException exception) {
                            tasksInterrupted.countDown();
                            Thread.currentThread().interrupt();
                        }
                    }));
            callerInterruptRestored.set(Thread.currentThread().isInterrupted());
        });

        assertThat(tasksStarted.await(1, TimeUnit.SECONDS)).isTrue();
        caller.interrupt();
        caller.join(Duration.ofSeconds(1));

        assertThat(caller.isAlive()).isFalse();
        assertThat(tasksInterrupted.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(callerInterruptRestored).isTrue();
        assertThat(resultRef.get().outcomes()).containsOnly(
                entry(AgentRole.TECHNICAL_ANALYST, SupplementalAgentRunner.Outcome.INTERRUPTED),
                entry(AgentRole.SENTIMENT_ANALYST, SupplementalAgentRunner.Outcome.INTERRUPTED));
    }

    @Test
    void run_executesOnlyTheRequestedRole() {
        SupplementalAgentRunner runner = runner(2, Duration.ofSeconds(1));
        AnalysisContext context = context("single-role");

        SupplementalAgentRunner.RunResult result = runner.run(
                "pipeline",
                context,
                List.of(AgentRole.SENTIMENT_ANALYST),
                role -> context.markAgentCompleted(
                        role,
                        AgentOutput.success(role, "ok", "thesis")));

        assertThat(result.outcomes()).containsOnly(
                entry(AgentRole.SENTIMENT_ANALYST, SupplementalAgentRunner.Outcome.SUCCESS));
        assertThat(context.getExecutionTrace()).doesNotContainKey(AgentRole.TECHNICAL_ANALYST);
    }

    private SupplementalAgentRunner runner(int maxConcurrency, Duration timeout) {
        SupplementalAgentProperties properties = new SupplementalAgentProperties();
        properties.setMaxConcurrency(maxConcurrency);
        properties.setTimeout(timeout);
        return new SupplementalAgentRunner(
                properties,
                mock(ExecutionEventPublisher.class),
                new SimpleMeterRegistry());
    }

    private AnalysisContext context(String suffix) {
        return AnalysisContext.builder()
                .sessionId("session-" + suffix)
                .stockCode("600519")
                .build();
    }

    private void awaitBarrier(CyclicBarrier barrier) {
        try {
            barrier.await(1, TimeUnit.SECONDS);
        } catch (BrokenBarrierException | java.util.concurrent.TimeoutException exception) {
            throw new IllegalStateException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(1, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
