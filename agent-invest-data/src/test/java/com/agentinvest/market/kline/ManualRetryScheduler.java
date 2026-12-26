package com.agentinvest.market.kline;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 测试直接推进调度，不为退避等待真实墙钟时间。 */
final class ManualRetryScheduler extends ScheduledThreadPoolExecutor {
    private final List<Task> tasks = new ArrayList<>();
    private final boolean runZeroDelayInline;

    ManualRetryScheduler() {
        this(false);
    }

    ManualRetryScheduler(boolean runZeroDelayInline) {
        super(1);
        this.runZeroDelayInline = runZeroDelayInline;
    }

    @Override public synchronized ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
        if (isShutdown()) throw new RejectedExecutionException();
        Task task = new Task(command, unit.toNanos(delay));
        tasks.add(task);
        if (runZeroDelayInline && delay == 0) {
            task.run();
        }
        notifyAll();
        return task;
    }

    synchronized void awaitPending(int count) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (pending() < count && System.nanoTime() < until) wait(10);
        if (pending() < count) throw new AssertionError("Expected " + count + " pending timers");
    }
    synchronized int pending() { return (int) tasks.stream().filter(t -> !t.isDone()).count(); }
    void fireRetry() { take(false).run(); }
    void fireDeadline() { take(true).run(); }
    private synchronized Task take(boolean latest) {
        var ordered = tasks.stream().filter(t -> !t.isDone()).sorted(Comparator.comparingLong(t -> t.delay)).toList();
        if (ordered.isEmpty()) throw new AssertionError("No timer");
        return ordered.get(latest ? ordered.size() - 1 : 0);
    }
    private static final class Task extends FutureTask<Void> implements ScheduledFuture<Void> {
        private final long delay;
        Task(Runnable command, long delay) { super(command, null); this.delay = delay; }
        @Override public long getDelay(TimeUnit unit) { return unit.convert(delay, TimeUnit.NANOSECONDS); }
        @Override public int compareTo(Delayed other) { return Long.compare(delay, other.getDelay(TimeUnit.NANOSECONDS)); }
    }
}
