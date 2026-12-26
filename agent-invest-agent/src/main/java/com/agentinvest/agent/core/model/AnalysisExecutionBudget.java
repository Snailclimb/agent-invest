package com.agentinvest.agent.core.model;

import java.time.Duration;
import java.util.function.LongSupplier;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/** 会话独占、角色共享的预算。按单调时钟检查期限，预占不退款。 */
public final class AnalysisExecutionBudget {
    private final long timeoutNanos;
    private final int maxModelCalls;
    private final int maxToolCalls;
    private final LongSupplier nanoTime;
    private final long startedAt;
    private final Sinks.One<AnalysisBudgetException.Reason> stopped = Sinks.one();
    private int modelCalls;
    private int toolCalls;
    private AnalysisBudgetException.Reason failure;
    private boolean finished;
    private long elapsedAtFinish;

    public AnalysisExecutionBudget(Duration timeout, int maxModelCalls, int maxToolCalls) {
        this(timeout, maxModelCalls, maxToolCalls, System::nanoTime);
    }

    AnalysisExecutionBudget(Duration timeout, int maxModelCalls, int maxToolCalls, LongSupplier nanoTime) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()
                || timeout.compareTo(Duration.ofHours(1)) > 0 || maxModelCalls < 1 || maxToolCalls < 1) {
            throw new IllegalArgumentException("analysis budget requires positive limits and timeout <= 1h");
        }
        this.timeoutNanos = timeout.toNanos();
        this.maxModelCalls = maxModelCalls;
        this.maxToolCalls = maxToolCalls;
        this.nanoTime = nanoTime;
        this.startedAt = nanoTime.getAsLong();
    }

    public synchronized void check() {
        if (failure != null) throw new AnalysisBudgetException(failure);
        if (finished) throw new AnalysisBudgetException(AnalysisBudgetException.Reason.ANALYSIS_EXECUTION_FINISHED);
        if (elapsed() >= timeoutNanos) {
            throw terminate(AnalysisBudgetException.Reason.ANALYSIS_DEADLINE_EXCEEDED);
        }
    }

    /** 模型尝试进入韧性准入之前预占；重试每次同样预占，拒绝不退款。 */
    public synchronized void reserveModelCall() {
        check();
        if (modelCalls >= maxModelCalls) {
            throw terminate(AnalysisBudgetException.Reason.ANALYSIS_MODEL_BUDGET_EXHAUSTED);
        }
        modelCalls++;
    }

    /** 整批预占，额度不足时一个工具也不派发；含之后可能被鉴权拒绝的请求。 */
    public synchronized void reserveToolCalls(int count) {
        if (count < 0) throw new IllegalArgumentException("tool count must not be negative");
        check();
        if (count > maxToolCalls - toolCalls) {
            throw terminate(AnalysisBudgetException.Reason.ANALYSIS_TOOL_BUDGET_EXHAUSTED);
        }
        toolCalls += count;
    }

    /** 绝对期限不会因 onNext 续期；一个角色耗尽预算会终止其他角色的等待。 */
    public <T> Flux<T> guard(Flux<T> source) {
        return Flux.defer(() -> {
            long remaining;
            synchronized (this) {
                check();
                remaining = Math.max(1, timeoutNanos - elapsed());
            }
            Mono<AnalysisBudgetException.Reason> deadline = Mono.delay(Duration.ofNanos(remaining))
                    .map(ignored -> expire());
            // takeUntilOther 的 other.onError 不会取消主订阅。先发停止值取消源，再检查原因报错。
            return source.takeUntilOther(Mono.firstWithSignal(stopped.asMono(), deadline))
                    .concatWith(Flux.defer(() -> {
                        check();
                        return Flux.empty();
                    }));
        });
    }

    private synchronized AnalysisBudgetException.Reason expire() {
        if (finished) return AnalysisBudgetException.Reason.ANALYSIS_EXECUTION_FINISHED;
        terminate(AnalysisBudgetException.Reason.ANALYSIS_DEADLINE_EXCEEDED);
        return failure;
    }

    private AnalysisBudgetException terminate(AnalysisBudgetException.Reason reason) {
        if (failure == null) {
            failure = reason;
            stopped.tryEmitValue(reason);
        }
        return new AnalysisBudgetException(failure);
    }

    public synchronized AnalysisBudgetException.Reason failureReason() {
        return failure;
    }

    /** 成功检查与封闭在同一临界区，避免检查后、封闭前被期限线程判为失败。 */
    public synchronized void complete() {
        check();
        finish();
    }

    /** 在提交终态之前封闭预算，迟到工作不能再发起调用；不把成功改成预算失败。 */
    public synchronized void finish() {
        if (!finished) {
            elapsedAtFinish = elapsed();
            finished = true;
            stopped.tryEmitValue(AnalysisBudgetException.Reason.ANALYSIS_EXECUTION_FINISHED);
        }
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(timeoutNanos / 1_000_000, maxModelCalls, maxToolCalls, modelCalls, toolCalls,
                (finished ? elapsedAtFinish : elapsed()) / 1_000_000,
                failure == null ? null : failure.name(), finished);
    }

    private long elapsed() {
        return Math.max(0, nanoTime.getAsLong() - startedAt);
    }

    public record Snapshot(long timeoutMs, int maxModelCalls, int maxToolCalls, int modelCalls,
                           int toolCalls, long elapsedMs, String failureCode, boolean finished) { }
}
