package com.agentinvest.market.kline;

import com.stock.crawler.util.RequestDeadline;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

/** 延后准入不占用抓取线程；首轮、排队和延后任务共同受同一个容量与 deadline 限制。 */
public final class KLineAdmissionRetryExecutor implements AutoCloseable {
    public record Step<T>(T result, Duration delay) {
        public static <T> Step<T> done(T result) { return new Step<>(result, null); }
    }

    private final Executor executor;
    private final ScheduledExecutorService scheduler;
    private final Semaphore capacity;
    private final MeterRegistry registry;
    private final Set<Runnable> shutdowns = ConcurrentHashMap.newKeySet();
    private boolean closed;

    public KLineAdmissionRetryExecutor(Executor executor, ScheduledExecutorService scheduler,
            int maxPending, MeterRegistry registry) {
        this.executor = executor;
        this.scheduler = scheduler;
        this.capacity = new Semaphore(maxPending);
        this.registry = registry;
        registry.gauge("agentinvest.market.kline.retry.pending", shutdowns, Set::size);
    }

    public synchronized <T> CompletableFuture<T> submit(RequestDeadline deadline,
            BiFunction<RequestDeadline, BooleanSupplier, Step<T>> operation, Function<String, T> stoppedResult) {
        if (closed || !capacity.tryAcquire()) {
            record("rejected");
            return CompletableFuture.completedFuture(stoppedResult.apply("busy"));
        }
        Job<T> job = new Job<>(deadline, operation, stoppedResult);
        Runnable shutdown = () -> job.stop("busy");
        shutdowns.add(shutdown);
        job.future.whenComplete((_, error) -> {
            job.cancelTimers();
            shutdowns.remove(shutdown);
            capacity.release();
        });
        try {
            job.setTimer(job.deadlineTimer, scheduler.schedule(() -> job.stop("timeout"),
                    deadline.remainingNanos(), TimeUnit.NANOSECONDS));
            job.dispatch();
        } catch (com.stock.crawler.exception.RequestBudgetExceededException ex) {
            job.stop("timeout");
        } catch (java.io.InterruptedIOException ex) {
            Thread.currentThread().interrupt();
            job.stop("interrupted");
        } catch (RejectedExecutionException ex) {
            job.stop("busy");
        }
        return job.future;
    }

    private void record(String outcome) {
        registry.counter("agentinvest.market.kline.admission.retry", "outcome", outcome).increment();
    }

    private final class Job<T> {
        private final CompletableFuture<T> future = new CompletableFuture<>();
        private final AtomicReference<ScheduledFuture<?>> deadlineTimer = new AtomicReference<>();
        private final AtomicReference<PendingRetry> retryTimer = new AtomicReference<>();
        private final RequestDeadline deadline;
        private final BiFunction<RequestDeadline, BooleanSupplier, Step<T>> operation;
        private final Function<String, T> stoppedResult;

        private Job(RequestDeadline deadline, BiFunction<RequestDeadline, BooleanSupplier, Step<T>> operation,
                Function<String, T> stoppedResult) {
            this.deadline = deadline;
            this.operation = operation;
            this.stoppedResult = stoppedResult;
        }

        private void dispatch() {
            if (future.isDone()) return;
            if (deadline.expired()) { stop("timeout"); return; }
            try { executor.execute(this::run); }
            catch (RejectedExecutionException ex) { stop("busy"); }
        }

        private void run() {
            if (future.isDone()) return;
            if (deadline.expired()) { stop("timeout"); return; }
            if (Thread.currentThread().isInterrupted()) { stop("interrupted"); return; }
            try {
                Step<T> step = operation.apply(deadline, future::isDone);
                if (future.isDone()) return;
                if (deadline.expired()) { stop("timeout"); return; }
                if (Thread.currentThread().isInterrupted()) { stop("interrupted"); return; }
                if (step.delay() == null) {
                    future.complete(step.result());
                    return;
                }
                record("scheduled");
                registry.timer("agentinvest.market.kline.admission.wait")
                        .record(step.delay());
                scheduleRetry(step.delay());
            } catch (RejectedExecutionException ex) {
                stop("busy");
            } catch (RuntimeException ex) {
                future.completeExceptionally(ex);
            }
        }

        private void stop(String reason) {
            if (future.complete(stoppedResult.apply(reason))) record(reason);
        }

        private void scheduleRetry(Duration delay) {
            // 先登记本轮归属，零延迟回调可能在 schedule 返回前已安排下一轮。
            var retry = new PendingRetry();
            retryTimer.set(retry);
            retry.handle = scheduler.schedule(() -> {
                if (retryTimer.compareAndSet(retry, null)) {
                    dispatch();
                }
            }, delay.toNanos(), TimeUnit.NANOSECONDS);
            if (future.isDone()) {
                retryTimer.compareAndSet(retry, null);
                retry.cancel();
            }
        }

        private void setTimer(AtomicReference<ScheduledFuture<?>> slot, ScheduledFuture<?> timer) {
            ScheduledFuture<?> previous = slot.getAndSet(timer);
            if (previous != null) previous.cancel(false);
            if (future.isDone()) timer.cancel(false);
        }

        private void cancelTimers() {
            ScheduledFuture<?> deadline = deadlineTimer.getAndSet(null);
            if (deadline != null) {
                deadline.cancel(false);
            }
            PendingRetry retry = retryTimer.getAndSet(null);
            if (retry != null) {
                retry.cancel();
            }
        }
    }

    private static final class PendingRetry {
        private volatile ScheduledFuture<?> handle;

        private void cancel() {
            ScheduledFuture<?> scheduled = handle;
            if (scheduled != null) {
                scheduled.cancel(false);
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        shutdowns.forEach(Runnable::run);
        scheduler.shutdownNow();
    }
}
