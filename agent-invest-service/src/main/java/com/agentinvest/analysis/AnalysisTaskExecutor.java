package com.agentinvest.analysis;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 股票分析专用的实例级有界执行器。运行槽覆盖编排、终态收尾及后处理；
 * 排队期限独立于 SSE 连接，开始执行与超时拒绝只能有一个获胜者。
 */
@Slf4j
@Component
public class AnalysisTaskExecutor implements SmartLifecycle {

    private final ThreadPoolExecutor workers;
    private final ScheduledThreadPoolExecutor timeouts;
    private final long queueTimeoutNanos;
    private final MeterRegistry metrics;
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicInteger running = new AtomicInteger();

    public AnalysisTaskExecutor(AnalysisCapacityProperties properties, MeterRegistry metrics) {
        this.metrics = metrics;
        this.queueTimeoutNanos = properties.getQueueTimeout().toNanos();
        BlockingQueue<Runnable> queue = properties.getQueueCapacity() == 0
                ? new SynchronousQueue<>() : new ArrayBlockingQueue<>(properties.getQueueCapacity());
        workers = new ThreadPoolExecutor(properties.getMaxConcurrent(), properties.getMaxConcurrent(),
                0, TimeUnit.MILLISECONDS, queue,
                Thread.ofPlatform().daemon(true).name("analysis-worker-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        timeouts = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon(true).name("analysis-queue-timeout-", 0).factory());
        timeouts.setRemoveOnCancelPolicy(true);
        timeouts.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        metrics.gauge("agentinvest.analysis.capacity.running", running);
        metrics.gauge("agentinvest.analysis.capacity.queued", workers, pool -> pool.getQueue().size());
    }

    /** 拒绝时同步或在超时线程回调；每个任务只执行 action 或 onRejected 其中一个。 */
    public void submit(Runnable action, Consumer<AnalysisCapacityException> onRejected) {
        submit(null, action, onRejected);
    }

    public void submit(String sessionId, Runnable action, Consumer<AnalysisCapacityException> onRejected) {
        submit(sessionId, action, onRejected, () -> { });
    }

    /** Only the path that wins the queued task transition runs its action or terminal callback. */
    public void submit(String sessionId, Runnable action, Consumer<AnalysisCapacityException> onRejected,
            Runnable onCancelled) {
        QueuedTask task = new QueuedTask(sessionId, Objects.requireNonNull(action),
                Objects.requireNonNull(onRejected), Objects.requireNonNull(onCancelled));
        try {
            synchronized (task) {
                if (stopped.get()) {
                    throw new RejectedExecutionException("analysis executor stopped");
                }
                workers.execute(task);
                // 与 run/reject 使用同一把锁，避免超时移除后任务才入队，或遗留取消不了的 timer。
                task.timeout = timeouts.schedule(
                        () -> task.reject(AnalysisCapacityException.Reason.ANALYSIS_QUEUE_TIMEOUT),
                        Math.max(0, queueTimeoutNanos - (System.nanoTime() - task.submittedAt)),
                        TimeUnit.NANOSECONDS);
            }
        } catch (RejectedExecutionException exception) {
            task.reject(stopped.get()
                    ? AnalysisCapacityException.Reason.ANALYSIS_EXECUTOR_STOPPED
                    : AnalysisCapacityException.Reason.ANALYSIS_CAPACITY_FULL);
        }
    }

    public void cancelQueued(String sessionId) {
        for (Runnable waiting : workers.getQueue()) {
            QueuedTask task = (QueuedTask) waiting;
            if (sessionId.equals(task.sessionId) && task.removeWaiting()) {
                task.recordWait("cancelled");
                try {
                    task.onCancelled.run();
                } catch (RuntimeException exception) {
                    log.error("analysis_queue_cancellation_cleanup_failed sessionId={}", sessionId, exception);
                }
                return;
            }
        }
    }

    @Override
    public void start() {
        // 线程按需创建；已经关闭的实例不重新开放，应用重启创建新实例。
    }

    @Override
    public boolean isRunning() {
        return !stopped.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }

    @Override
    public void stop() {
        // Lifecycle 在 Bean 销毁前运行，使排队失败回调仍能使用数据库和事件组件。
        close();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("analysis_workers_shutdown_timeout");
            }
            if (!timeouts.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                log.warn("analysis_queue_cleanup_shutdown_timeout");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @PreDestroy
    public void close() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        // 尚未开始的任务也必须经过应用层失败收尾，不能静默丢掉数据库中的 RUNNING。
        workers.shutdownNow().forEach(task ->
                ((QueuedTask) task).reject(AnalysisCapacityException.Reason.ANALYSIS_EXECUTOR_STOPPED));
        timeouts.shutdown();
    }

    private enum State { WAITING, RUNNING, REJECTED, FINISHED }

    private final class QueuedTask implements Runnable {
        private final String sessionId;
        private final Runnable action;
        private final Consumer<AnalysisCapacityException> onRejected;
        private final Runnable onCancelled;
        private final long submittedAt = System.nanoTime();
        private State state = State.WAITING;
        private ScheduledFuture<?> timeout;

        private QueuedTask(String sessionId, Runnable action, Consumer<AnalysisCapacityException> onRejected,
                Runnable onCancelled) {
            this.sessionId = sessionId;
            this.action = action;
            this.onRejected = onRejected;
            this.onCancelled = onCancelled;
        }

        @Override
        public void run() {
            AnalysisCapacityException.Reason rejection;
            synchronized (this) {
                if (state != State.WAITING) {
                    return;
                }
                rejection = stopped.get() ? AnalysisCapacityException.Reason.ANALYSIS_EXECUTOR_STOPPED
                        : System.nanoTime() - submittedAt >= queueTimeoutNanos
                                ? AnalysisCapacityException.Reason.ANALYSIS_QUEUE_TIMEOUT : null;
                if (rejection == null) {
                    state = State.RUNNING;
                    cancelTimeout();
                }
            }
            if (rejection != null) {
                reject(rejection);
                return;
            }
            recordWait("started");
            running.incrementAndGet();
            long startedAt = System.nanoTime();
            try {
                action.run();
            } finally {
                running.decrementAndGet();
                Timer.builder("agentinvest.analysis.capacity.execution.duration").register(metrics)
                        .record(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
                synchronized (this) {
                    state = State.FINISHED;
                }
            }
        }

        private void reject(AnalysisCapacityException.Reason reason) {
            if (!removeWaiting()) return;
            recordWait(reason.name());
            metrics.counter("agentinvest.analysis.capacity.rejections", "reason", reason.name()).increment();
            try {
                onRejected.accept(new AnalysisCapacityException(reason));
            } catch (RuntimeException exception) {
                log.error("analysis_capacity_rejection_cleanup_failed reason={}", reason, exception);
            }
        }

        private synchronized boolean removeWaiting() {
            if (state != State.WAITING) return false;
            state = State.REJECTED;
            cancelTimeout();
            workers.remove(this);
            return true;
        }

        private void cancelTimeout() {
            if (timeout != null) {
                timeout.cancel(false);
            }
        }

        private void recordWait(String outcome) {
            Timer.builder("agentinvest.analysis.capacity.wait.duration").tag("outcome", outcome)
                    .register(metrics).record(System.nanoTime() - submittedAt, TimeUnit.NANOSECONDS);
        }
    }
}
