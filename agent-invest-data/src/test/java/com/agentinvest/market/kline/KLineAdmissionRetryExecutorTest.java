package com.agentinvest.market.kline;

import com.stock.crawler.util.RequestDeadline;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KLineAdmissionRetryExecutorTest {
    @Test
    void immediateRetryCanScheduleNextRetryBeforeItsOwnHandleIsReturned() {
        var scheduler = new ManualRetryScheduler(true);
        var calls = new AtomicInteger();
        try (var runner = new KLineAdmissionRetryExecutor(
                Runnable::run, scheduler, 1, new SimpleMeterRegistry())) {
            var future = runner.submit(RequestDeadline.after(Duration.ofSeconds(10)),
                    (_, stopped) -> switch (calls.incrementAndGet()) {
                        case 1 -> new KLineAdmissionRetryExecutor.Step<>("fallback", Duration.ZERO);
                        case 2 -> new KLineAdmissionRetryExecutor.Step<>("fallback", Duration.ofSeconds(1));
                        default -> KLineAdmissionRetryExecutor.Step.done("fresh");
                    }, reason -> reason);

            assertEquals(2, calls.get());
            scheduler.fireRetry();
            assertEquals("fresh", future.getNow(null));
            assertEquals(3, calls.get());
            assertEquals(0, scheduler.pending());
        }
    }

    @Test void delayedQueriesKeepCapacityWithoutHoldingWorkerOrLeakingTimers() {
        var scheduler = new ManualRetryScheduler();
        var work = new ArrayList<Runnable>();
        try (var runner = new KLineAdmissionRetryExecutor(work::add, scheduler, 1, new SimpleMeterRegistry())) {
            var calls = new AtomicInteger();
            var future = runner.submit(RequestDeadline.after(Duration.ofSeconds(10)), (deadline, stopped) -> {
                return calls.incrementAndGet() == 1
                        ? new KLineAdmissionRetryExecutor.Step<>("fallback", Duration.ofSeconds(1))
                        : KLineAdmissionRetryExecutor.Step.done("fresh");
            }, reason -> reason);
            work.removeFirst().run();
            assertTrue(work.isEmpty(), "Worker released during delay");
            assertFalse(future.isDone());
            assertEquals("busy", runner.submit(RequestDeadline.after(Duration.ofSeconds(10)),
                    (_, stopped) -> KLineAdmissionRetryExecutor.Step.done("unused"), reason -> reason).join());
            scheduler.fireRetry();
            work.removeFirst().run();
            assertEquals("fresh", future.join());
            assertEquals(0, scheduler.pending());
            var next = runner.submit(RequestDeadline.after(Duration.ofSeconds(10)),
                    (_, stopped) -> KLineAdmissionRetryExecutor.Step.done("next"), reason -> reason);
            work.removeFirst().run();
            assertEquals("next", next.join());
        }
    }

    @Test void deadlineCancelsDelayAndQueuedWorkDoesNotStart() {
        var scheduler = new ManualRetryScheduler();
        var work = new ArrayList<Runnable>();
        var calls = new AtomicInteger();
        try (var runner = new KLineAdmissionRetryExecutor(work::add, scheduler, 1, new SimpleMeterRegistry())) {
            var future = runner.submit(RequestDeadline.after(Duration.ofSeconds(10)), (_, stopped) -> {
                calls.incrementAndGet(); return KLineAdmissionRetryExecutor.Step.done("fresh");
            }, reason -> reason);
            scheduler.fireDeadline();
            work.removeFirst().run();
            assertEquals("timeout", future.join());
            assertEquals(0, calls.get());
            assertEquals(0, scheduler.pending());
        }
    }

    @Test void shutdownCompletesDelayedQueriesAndRejectsNewOnes() {
        var scheduler = new ManualRetryScheduler();
        var runner = new KLineAdmissionRetryExecutor(Runnable::run, scheduler, 1, new SimpleMeterRegistry());
        var future = runner.submit(RequestDeadline.after(Duration.ofSeconds(10)),
                (_, stopped) -> new KLineAdmissionRetryExecutor.Step<>("fallback", Duration.ofSeconds(1)), reason -> reason);
        runner.close();
        assertEquals("busy", future.join());
        assertEquals(0, scheduler.pending());
        assertEquals("busy", runner.submit(RequestDeadline.after(Duration.ofSeconds(10)),
                (_, stopped) -> KLineAdmissionRetryExecutor.Step.done("unused"), reason -> reason).join());
    }

    @Test void resubmissionFailureReturnsBusyAndReleasesCapacity() {
        var scheduler = new ManualRetryScheduler();
        var submissions = new AtomicInteger();
        try (var runner = new KLineAdmissionRetryExecutor(command -> {
            if (submissions.incrementAndGet() > 1) throw new RejectedExecutionException();
            command.run();
        }, scheduler, 1, new SimpleMeterRegistry())) {
            var future = runner.submit(RequestDeadline.after(Duration.ofSeconds(10)),
                    (_, stopped) -> new KLineAdmissionRetryExecutor.Step<>("fallback", Duration.ofSeconds(1)), reason -> reason);
            scheduler.fireRetry();
            assertEquals("busy", future.join());
            assertEquals(0, scheduler.pending());
        }
    }

    @Test void schedulerRejectionAndOperationFailureDoNotLeakCapacity() {
        var scheduler = new ManualRetryScheduler();
        try (var runner = new KLineAdmissionRetryExecutor(Runnable::run, scheduler, 1, new SimpleMeterRegistry())) {
            var failed = runner.submit(RequestDeadline.after(Duration.ofSeconds(10)), (_, stopped) -> {
                throw new IllegalStateException("provider failed");
            }, reason -> reason);
            assertTrue(failed.isCompletedExceptionally());
            assertEquals(0, scheduler.pending());
            scheduler.shutdownNow();
            assertEquals("busy", runner.submit(RequestDeadline.after(Duration.ofSeconds(10)),
                    (_, stopped) -> KLineAdmissionRetryExecutor.Step.done("unused"), reason -> reason).join());
        }
    }
}
