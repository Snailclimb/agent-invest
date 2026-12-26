package com.agentinvest.agent.core.model;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(10)
class AnalysisExecutionBudgetTest {
    @Test
    void concurrentRolesCanReserveLastModelCallOnlyOnce() throws Exception {
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(30), 1, 20);
        var admitted = new AtomicInteger();
        var rejected = new AtomicInteger();
        var ready = new CountDownLatch(30);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int index = 0; index < 30; index++) {
                executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try { budget.reserveModelCall(); admitted.incrementAndGet(); }
                    catch (AnalysisBudgetException error) { rejected.incrementAndGet(); }
                    return null;
                });
            }
            ready.await();
            start.countDown();
        }
        assertThat(admitted).hasValue(1);
        assertThat(rejected).hasValue(29);
        assertThat(budget.snapshot().modelCalls()).isEqualTo(1);
        assertThatThrownBy(() -> budget.reserveToolCalls(1)).isInstanceOf(AnalysisBudgetException.class);
    }

    @Test
    void toolBatchReservationIsAtomicAndCannotOverflow() {
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(30), 2, 3);
        budget.reserveToolCalls(1);
        assertThatThrownBy(() -> budget.reserveToolCalls(Integer.MAX_VALUE))
                .isInstanceOf(AnalysisBudgetException.class);
        assertThat(budget.snapshot().toolCalls()).isEqualTo(1);
        assertThat(budget.failureReason()).isEqualTo(AnalysisBudgetException.Reason.ANALYSIS_TOOL_BUDGET_EXHAUSTED);
    }

    @Test
    void concurrentRolesCannotOverspendToolBatchBudget() throws Exception {
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(30), 20, 3);
        var admitted = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) executor.submit(() -> {
                try { budget.reserveToolCalls(2); admitted.incrementAndGet(); }
                catch (AnalysisBudgetException expected) { }
            });
        }
        assertThat(admitted).hasValue(1);
        assertThat(budget.snapshot().toolCalls()).isEqualTo(2);
    }

    @Test
    void deadlineIncludesTimeBeforeFirstCallAndDoesNotReset() {
        var clock = new AtomicLong();
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(1), 10, 10, clock::get);
        clock.set(999_999_999);
        budget.reserveModelCall();
        clock.incrementAndGet();
        assertThatThrownBy(budget::reserveModelCall).isInstanceOf(AnalysisBudgetException.class);
        assertThat(budget.snapshot().modelCalls()).isEqualTo(1);
        assertThat(budget.failureReason()).isEqualTo(AnalysisBudgetException.Reason.ANALYSIS_DEADLINE_EXCEEDED);
        assertThatThrownBy(budget::complete).isInstanceOf(AnalysisBudgetException.class);
    }

    @Test
    void absoluteDeadlineCancelsEvenContinuouslyEmittingStream() {
        var budget = new AnalysisExecutionBudget(Duration.ofMillis(300), 10, 10);
        var received = new AtomicInteger();
        var cancelled = new AtomicInteger();
        assertThatThrownBy(() -> budget.guard(Flux.concat(Flux.just(0L), Flux.interval(Duration.ofMillis(5)))
                        .doOnCancel(cancelled::incrementAndGet)).doOnNext(value -> received.incrementAndGet()).blockLast())
                .isInstanceOf(AnalysisBudgetException.class);
        assertThat(received.get()).isPositive();
        assertThat(cancelled).hasValue(1);
        assertThat(budget.failureReason()).isEqualTo(AnalysisBudgetException.Reason.ANALYSIS_DEADLINE_EXCEEDED);
    }

    @Test
    void oneRoleExhaustingToolsCancelsSiblingAndFirstReasonRemainsStable() {
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(30), 5, 1);
        var cancelled = new AtomicInteger();
        var errors = new java.util.concurrent.CopyOnWriteArrayList<Throwable>();
        var subscription = budget.guard(Flux.never().doOnCancel(cancelled::incrementAndGet))
                .subscribe(value -> { }, errors::add);
        assertThatThrownBy(() -> budget.reserveToolCalls(2)).isInstanceOf(AnalysisBudgetException.class);
        budget.finish();
        assertThat(cancelled).hasValue(1);
        assertThat(errors).singleElement().isInstanceOf(AnalysisBudgetException.class);
        assertThat(budget.failureReason()).isEqualTo(AnalysisBudgetException.Reason.ANALYSIS_TOOL_BUDGET_EXHAUSTED);
        subscription.dispose();
    }

    @Test
    void finishedBudgetRejectsLateCallsWithoutInventingFailureAndFreezesSnapshot() {
        var clock = new AtomicLong();
        var budget = new AnalysisExecutionBudget(Duration.ofSeconds(1), 5, 5, clock::get);
        budget.reserveModelCall();
        clock.set(10_000_000);
        budget.complete();
        var snapshot = budget.snapshot();
        clock.set(2_000_000_000);
        assertThatThrownBy(budget::reserveModelCall).isInstanceOf(AnalysisBudgetException.class);
        assertThat(budget.snapshot()).isEqualTo(snapshot);
        assertThat(budget.failureReason()).isNull();
        assertThat(snapshot.elapsedMs()).isEqualTo(10);
    }

    @Test
    void invalidLimitsFailFast() {
        for (var duration : List.of(Duration.ZERO, Duration.ofSeconds(-1), Duration.ofHours(2))) {
            assertThatThrownBy(() -> new AnalysisExecutionBudget(duration, 1, 1))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new AnalysisExecutionBudget(Duration.ofMinutes(1), 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
