package com.agentinvest.analysis;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(10)
class AnalysisTaskExecutorTest {

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private AnalysisTaskExecutor executor;

    @AfterEach
    void close() {
        if (executor != null) executor.close();
        metrics.close();
    }

    private AnalysisTaskExecutor executor(int concurrent, int queued, Duration timeout) {
        var properties = new AnalysisCapacityProperties();
        properties.setMaxConcurrent(concurrent);
        properties.setQueueCapacity(queued);
        properties.setQueueTimeout(timeout);
        executor = new AnalysisTaskExecutor(properties, metrics);
        return executor;
    }

    @Test
    void boundsRunningAndQueuedTasksAndNeverRunsOverflowOnCaller() throws Exception {
        executor(1, 1, Duration.ofSeconds(5));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var rejected = new CopyOnWriteArrayList<AnalysisCapacityException>();
        executor.submit(() -> { started.countDown(); await(release); }, rejected::add);
        await(started);
        executor.submit(finished::countDown, rejected::add);
        var overflowRuns = new AtomicInteger();
        executor.submit(overflowRuns::incrementAndGet, rejected::add);

        assertThat(rejected).singleElement().extracting(AnalysisCapacityException::getReason)
                .isEqualTo(AnalysisCapacityException.Reason.ANALYSIS_CAPACITY_FULL);
        assertThat(overflowRuns).hasValue(0);
        assertThat(metrics.get("agentinvest.analysis.capacity.running").gauge().value()).isEqualTo(1);
        assertThat(metrics.get("agentinvest.analysis.capacity.queued").gauge().value()).isEqualTo(1);
        release.countDown();
        await(finished);
    }

    @Test
    void expiresQueuedTaskWithoutWaitingForActiveTaskAndImmediatelyFreesQueue() throws Exception {
        executor(1, 1, Duration.ofMillis(150));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var expired = new CountDownLatch(1);
        var replacementFinished = new CountDownLatch(1);
        var queuedRuns = new AtomicInteger();
        var rejected = new CopyOnWriteArrayList<AnalysisCapacityException>();
        executor.submit(() -> { started.countDown(); await(release); }, rejected::add);
        await(started);
        executor.submit(queuedRuns::incrementAndGet, error -> { rejected.add(error); expired.countDown(); });
        await(expired);

        assertThat(rejected).singleElement().extracting(AnalysisCapacityException::getReason)
                .isEqualTo(AnalysisCapacityException.Reason.ANALYSIS_QUEUE_TIMEOUT);
        assertThat(metrics.get("agentinvest.analysis.capacity.queued").gauge().value()).isZero();
        executor.submit(replacementFinished::countDown, rejected::add);
        release.countDown();
        await(replacementFinished);
        assertThat(queuedRuns).hasValue(0);
        assertThat(rejected).hasSize(1);
    }

    @Test
    void queueTimeoutDoesNotCancelAlreadyRunningAnalysis() throws Exception {
        executor(1, 1, Duration.ofMillis(100));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var expired = new CountDownLatch(1);
        var activeFinished = new CountDownLatch(1);
        var activeRejections = new AtomicInteger();
        executor.submit(() -> {
            started.countDown();
            await(release);
            activeFinished.countDown();
        }, error -> activeRejections.incrementAndGet());
        await(started);
        // 等第二个任务超时，证明第一个已执行超过同一个排队期限。
        executor.submit(() -> { throw new AssertionError("expired task must not execute"); },
                error -> expired.countDown());
        await(expired);
        assertThat(activeRejections).hasValue(0);
        release.countDown();
        await(activeFinished);
    }

    @Test
    void zeroQueueRejectsImmediatelyWhenAllWorkersAreOccupied() throws Exception {
        executor(1, 0, Duration.ofSeconds(5));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var rejected = new CopyOnWriteArrayList<AnalysisCapacityException>();
        executor.submit(() -> { started.countDown(); await(release); }, rejected::add);
        await(started);
        executor.submit(() -> { throw new AssertionError("no queue"); }, rejected::add);
        assertThat(rejected).singleElement().extracting(AnalysisCapacityException::getReason)
                .isEqualTo(AnalysisCapacityException.Reason.ANALYSIS_CAPACITY_FULL);
        release.countDown();
    }

    @Test
    void shutdownRejectsWaitingAndNewTasksExactlyOnce() throws Exception {
        executor(1, 2, Duration.ofSeconds(5));
        var started = new CountDownLatch(1);
        var activeFinished = new CountDownLatch(1);
        var rejected = new CopyOnWriteArrayList<AnalysisCapacityException>();
        var queuedRuns = new AtomicInteger();
        executor.submit(() -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException expected) {
                Thread.currentThread().interrupt();
            } finally {
                activeFinished.countDown();
            }
        }, rejected::add);
        await(started);
        executor.submit(queuedRuns::incrementAndGet, rejected::add);
        executor.submit(queuedRuns::incrementAndGet, rejected::add);
        executor.close();
        executor.close();
        executor.submit(queuedRuns::incrementAndGet, rejected::add);
        await(activeFinished);
        assertThat(queuedRuns).hasValue(0);
        assertThat(rejected).hasSize(3).allSatisfy(error ->
                assertThat(error.getReason()).isEqualTo(AnalysisCapacityException.Reason.ANALYSIS_EXECUTOR_STOPPED));
    }

    @Test
    void simultaneousSubmittersCannotExceedCapacity() throws Exception {
        executor(2, 4, Duration.ofSeconds(5));
        var release = new CountDownLatch(1);
        var allSubmitted = new CountDownLatch(40);
        var completed = new CountDownLatch(6);
        var rejected = new CopyOnWriteArrayList<AnalysisCapacityException>();
        var running = new AtomicInteger();
        var maximum = new AtomicInteger();
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int index = 0; index < 40; index++) {
                callers.execute(() -> {
                    executor.submit(() -> {
                        maximum.accumulateAndGet(running.incrementAndGet(), Math::max);
                        await(release);
                        running.decrementAndGet();
                        completed.countDown();
                    }, rejected::add);
                    allSubmitted.countDown();
                });
            }
            await(allSubmitted);
            assertThat(rejected).hasSize(34);
            assertThat(metrics.get("agentinvest.analysis.capacity.queued").gauge().value()).isEqualTo(4);
            release.countDown();
            await(completed);
            assertThat(maximum.get()).isLessThanOrEqualTo(2);
        }
    }

    @Test
    void failedRejectionCallbackDoesNotRetainQueueSlotOrStopOtherTimeouts() throws Exception {
        executor(1, 2, Duration.ofMillis(100));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var secondExpired = new CountDownLatch(1);
        executor.submit(() -> { started.countDown(); await(release); }, error -> { });
        await(started);
        executor.submit(() -> { }, error -> { throw new IllegalStateException("database unavailable"); });
        executor.submit(() -> { }, error -> secondExpired.countDown());
        await(secondExpired);
        assertThat(metrics.get("agentinvest.analysis.capacity.queued").gauge().value()).isZero();
        release.countDown();
    }

    @Test
    void workerFailureStillReleasesCapacity() throws Exception {
        executor(1, 1, Duration.ofSeconds(5));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var nextFinished = new CountDownLatch(1);
        executor.submit(() -> {
            started.countDown();
            await(release);
            throw new IllegalStateException("unexpected task failure");
        }, error -> { });
        await(started);
        executor.submit(nextFinished::countDown, error -> { });
        release.countDown();
        await(nextFinished);
    }

    @Test
    void springStopsPendingTasksBeforeDestroyingTheirPersistenceDependency() {
        var persistenceDestroyed = new java.util.concurrent.atomic.AtomicBoolean();
        var rejectionBeforeDestroy = new java.util.concurrent.atomic.AtomicBoolean();
        var occupied = new CountDownLatch(1);
        var registry = new SimpleMeterRegistry();
        // 销毁顺序故意让依赖早于执行器；必须通过 Lifecycle stop 提前收尾。
        try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.registerBean("capacityProperties", AnalysisCapacityProperties.class, () -> {
                var properties = new AnalysisCapacityProperties();
                properties.setMaxConcurrent(1);
                return properties;
            });
            context.registerBean("metrics", SimpleMeterRegistry.class, () -> registry);
            context.registerBean("executor", AnalysisTaskExecutor.class);
            context.registerBean("persistence", org.springframework.beans.factory.DisposableBean.class,
                    () -> () -> persistenceDestroyed.set(true));
            context.refresh();
            var managed = context.getBean(AnalysisTaskExecutor.class);
            managed.submit(() -> {
                occupied.countDown();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException expected) {
                    Thread.currentThread().interrupt();
                }
            }, error -> { });
            await(occupied);
            managed.submit(() -> { throw new AssertionError("should remain queued"); },
                    error -> rejectionBeforeDestroy.set(!persistenceDestroyed.get()));
        }
        assertThat(persistenceDestroyed).isTrue();
        assertThat(rejectionBeforeDestroy).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 65})
    void rejectsInvalidConcurrency(int value) {
        assertThatThrownBy(() -> new AnalysisCapacityProperties().setMaxConcurrent(value))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 1001})
    void rejectsInvalidQueueSize(int value) {
        assertThatThrownBy(() -> new AnalysisCapacityProperties().setQueueCapacity(value))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnboundedOrInvalidTimeout() {
        for (Duration timeout : List.of(Duration.ZERO, Duration.ofSeconds(-1), Duration.ofHours(2))) {
            assertThatThrownBy(() -> new AnalysisCapacityProperties().setQueueTimeout(timeout))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new AnalysisCapacityProperties().setQueueTimeout(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).as("latch completed").isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
