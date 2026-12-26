package com.agentinvest.analysis;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;
import static com.agentinvest.common.monitor.RuntimeObservations.outcome;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisExecutionContract;
import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.vo.AnalysisResumeVO;
import com.agentinvest.agent.core.model.AnalysisBudgetException;
import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import io.micrometer.core.instrument.MeterRegistry;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.mcp.McpToolResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.function.Consumer;

/** 持有任务启动、终态提交和订阅的生命周期；模型调用不进入数据库事务。 */
@Slf4j
@Service
public class AnalysisExecutionService {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private final AgentOrchestrator orchestrator;
    private final AnalysisSessionDomainService sessions;
    private final ExecutionEventPublisher events;
    private final MemoryStorePort memory;
    private final McpToolResolver mcpTools;
    private final AnalysisTaskExecutor executor;
    private final AnalysisBudgetProperties budgetProperties;
    private final MeterRegistry metrics;

    public AnalysisExecutionService(AgentOrchestrator orchestrator, AnalysisSessionDomainService sessions,
                                    ExecutionEventPublisher events, MemoryStorePort memory,
                                    McpToolResolver mcpTools,
                                    AnalysisTaskExecutor executor, AnalysisBudgetProperties budgetProperties,
                                    MeterRegistry metrics) {
        this.orchestrator = orchestrator;
        this.sessions = sessions;
        this.events = events;
        this.memory = memory;
        this.mcpTools = mcpTools;
        this.executor = executor;
        this.budgetProperties = budgetProperties;
        this.metrics = metrics;
    }

    public boolean resume(AnalysisSession session, long afterSequence, Consumer<AgentMessage> subscriber) {
        return session.subscribeAndReplay(afterSequence, subscriber);
    }

    public AnalysisResumeVO cancel(Long userId, String sessionId) {
        AnalysisSessionEntity persisted = requireOwnedSession(userId, sessionId);
        if (AnalysisResumeService.TERMINAL.contains(persisted.getSessionStatus())) {
            return AnalysisResumeService.terminalResult(persisted);
        }

        AnalysisSession session = orchestrator.getSession(sessionId);
        if (session == null || !Objects.equals(session.getContext().getUserId(), userId)) {
            throw new BusinessException(ResultCode.CONFLICT, "当前实例无法取消此分析，请查看会话状态");
        }

        AnalysisExecutionBudget budget = null;
        boolean cancelled;
        synchronized (session.getTransitionLock()) {
            cancelled = sessions.markCancelled(session.getContext());
            if (cancelled) {
                session.cancel();
                budget = session.getContext().getExecutionBudget();
            }
        }
        if (cancelled) {
            if (budget != null) budget.finish();
            executor.cancelQueued(sessionId);
            metrics.counter("agentinvest.analysis.cancellations").increment();
            session.broadcast(AgentMessage.cancelled());
        }

        persisted = requireOwnedSession(userId, sessionId);
        if (!AnalysisResumeService.TERMINAL.contains(persisted.getSessionStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "分析状态已变化，请稍后重试");
        }
        return AnalysisResumeService.terminalResult(persisted);
    }

    private AnalysisSessionEntity requireOwnedSession(Long userId, String sessionId) {
        AnalysisSessionEntity persisted = sessions.getBySessionIdAndUser(sessionId, userId);
        if (persisted == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会话不存在或无权限访问");
        }
        return persisted;
    }

    public void submit(AnalysisSession session, Consumer<AgentMessage> subscriber, Runnable closeStream) {
        synchronized (session.getTransitionLock()) {
            // 在排队前领取；数据库条件更新裁决启动、取消与过期。
            if (!sessions.markRunning(session.getSessionId())) {
                throw new BusinessException(ResultCode.CONFLICT, "分析会话已启动、已结束或超过启动有效期");
            }
            session.addSubscriber(subscriber);
            session.start();
        }
        var observation = observations == null ? null : observations.start(Signal.ANALYSIS);
        var queueTiming = session.getContext().getExecutionAudit().stage("queue");
        long submittedAt = System.nanoTime();
        String sessionId = session.getSessionId();
        executor.submit(sessionId, () -> {
            queueTiming.close();
            execute(session, subscriber, closeStream, observation, submittedAt);
        }, ex -> {
            queueTiming.close();
            try {
                session.getContext().setFailureCode(ex.getReason().name());
                fail(session, ex);
            } finally {
                boolean cancelled = isCancelled(session);
                if (observation != null) observation.finish(cancelled ? Outcome.CANCELLED : Outcome.REJECTED);
                if (!cancelled) close(session, subscriber, closeStream);
                recordTimings(session, submittedAt, cancelled ? "cancelled" : "rejected");
            }
        }, () -> {
            queueTiming.close();
            if (observation != null) observation.finish(Outcome.CANCELLED);
            recordTimings(session, submittedAt, "cancelled");
        });
        // 取消可能在 RUNNING 领取之后、真正入队之前完成。
        if (isCancelled(session)) executor.cancelQueued(sessionId);
    }

    private void execute(AnalysisSession session, Consumer<AgentMessage> subscriber, Runnable closeStream,
            RuntimeObservations.Ticket observation, long submittedAt) {
        try {
            executeBody(session, subscriber, closeStream, observation);
        } finally {
            recordTimings(session, submittedAt,
                    switch (session.getStatus()) {
                        case COMPLETED -> "completed";
                        case CANCELLED -> "cancelled";
                        default -> "failed";
                    });
        }
    }

    private void executeBody(AnalysisSession session, Consumer<AgentMessage> subscriber, Runnable closeStream,
            RuntimeObservations.Ticket observation) {
        boolean completed = false;
        AnalysisExecutionBudget budget;
        synchronized (session.getTransitionLock()) {
            if (isCancelled(session)) {
                if (observation != null) observation.finish(Outcome.CANCELLED);
                return;
            }
            budget = budgetProperties.start();
            session.getContext().setExecutionBudget(budget);
        }
        try {
            orchestrator.execute(session);
            synchronized (session.getTransitionLock()) {
                if (isCancelled(session)) return;
                budget.complete();
                // 经 Spring 事务代理返回时，最终输出、证据和 COMPLETED 已提交。
                try (var timing = session.getContext().getExecutionAudit().stage("persist_completed")) {
                    if (!sessions.markCompleted(session.getContext())) {
                        throw new IllegalStateException("分析终态已被其他处理更新，本次结果未提交");
                    }
                }
                completed = true;
                session.complete();
            }
            try (var timing = session.getContext().getExecutionAudit().stage("terminal_event")) {
                session.broadcast(AgentMessage.complete());
                events.publishSessionComplete(session);
            }
        } catch (RuntimeException ex) {
            if (!completed) {
                budget.finish();
                AnalysisBudgetException.Reason reason = budget.failureReason();
                if (reason != null) {
                    session.getContext().setFailureCode(reason.name());
                    var failure = new AnalysisBudgetException(reason);
                    failure.initCause(ex);
                    fail(session, failure);
                } else {
                    fail(session, ex);
                }
            } else {
                log.warn("analysis_completion_delivery_failed sessionId={}", session.getSessionId(), ex);
            }
        } catch (Error fatal) {
            if (!completed) fail(session, new IllegalStateException("分析执行异常中断", fatal));
            throw fatal;
        } finally {
            budget.finish();
            boolean cancelled = isCancelled(session);
            String outcome = cancelled ? "CANCELLED" : budget.failureReason() != null ? budget.failureReason().name()
                    : completed ? "COMPLETED" : "FAILED";
            if (observation != null) observation.finish(outcome(outcome));
            metrics.counter("agentinvest.analysis.budget.executions", "outcome", outcome).increment();
            if (cancelled) {
                runSideEffect(session, "mcp_cleanup", () -> mcpTools.clearSessionCache(session.getSessionId()));
            } else {
                session.getContext().setPhase(completed
                        ? AnalysisContext.ExecutionPhase.COMPLETED : AnalysisContext.ExecutionPhase.FAILED);
                close(session, subscriber, closeStream);
            }
        }
        if (completed) {
            try (var timing = session.getContext().getExecutionAudit().stage("postprocessing")) {
                runSideEffect(session, "completion", () -> {
                    boolean memoryEligible = sessions.afterCompleted(session.getContext());
                    if (memoryEligible && AnalysisExecutionContract.requiresDecision(session.getContext())) {
                        runSideEffect(session, "memory", () -> memory.persistContext(session.getContext()));
                    }
                });
            }
        }
    }

    private void recordTimings(AnalysisSession session, long submittedAt, String outcome) {
        metrics.timer("agentinvest.analysis.wall.duration", "outcome", outcome)
                .record(System.nanoTime() - submittedAt, java.util.concurrent.TimeUnit.NANOSECONDS);
        session.getContext().getExecutionAudit().durationsNanos().forEach((stage, nanos) ->
                metrics.timer("agentinvest.analysis.stage.duration", "stage", stage)
                        .record(nanos, java.util.concurrent.TimeUnit.NANOSECONDS));
    }

    private void fail(AnalysisSession session, RuntimeException error) {
        String message = error.getMessage() == null || error.getMessage().isBlank()
                ? "分析执行失败" : error.getMessage();
        boolean persisted = false;
        synchronized (session.getTransitionLock()) {
            if (isCancelled(session)) return;
            session.getContext().setPhase(AnalysisContext.ExecutionPhase.FAILED);
            try (var timing = session.getContext().getExecutionAudit().stage("persist_failed")) {
                persisted = sessions.markFailed(session.getContext(), message);
            } catch (RuntimeException persistenceError) {
                log.error("analysis_failure_persist_failed sessionId={}", session.getSessionId(), persistenceError);
            }
            if (persisted) session.fail(message);
        }
        String expectedReason = switch (error) {
            case AnalysisCapacityException capacity -> capacity.getReason().name();
            case AnalysisBudgetException budget -> budget.getReason().name();
            default -> null;
        };
        if (expectedReason != null) {
            log.warn("analysis_execution_stopped sessionId={} reason={} failurePersisted={}",
                    session.getSessionId(), expectedReason, persisted);
        } else {
            log.error("analysis_execution_failed sessionId={} failurePersisted={}",
                    session.getSessionId(), persisted, error);
        }
        if (!persisted) {
            // 不把未知数据库状态伪装成已落库失败；状态查询优先读持久化记录。
            orchestrator.removeSession(session);
            message = message + "；未确认失败状态已保存，请刷新历史记录核对";
        }
        try (var timing = session.getContext().getExecutionAudit().stage("terminal_event")) {
            session.broadcast(AgentMessage.error(null, message));
            events.publishSessionError(session, error);
        }
        if (persisted) {
            try (var timing = session.getContext().getExecutionAudit().stage("postprocessing")) {
                String failureMessage = message;
                runSideEffect(session, "failure", () -> sessions.afterFailed(session.getContext(), failureMessage));
            }
        }
    }

    private boolean isCancelled(AnalysisSession session) {
        return session.getStatus() == AnalysisSession.SessionStatus.CANCELLED;
    }

    private void close(AnalysisSession session, Consumer<AgentMessage> subscriber, Runnable closeStream) {
        session.removeSubscriber(subscriber);
        runSideEffect(session, "sse_close", closeStream);
        runSideEffect(session, "mcp_cleanup", () -> mcpTools.clearSessionCache(session.getSessionId()));
    }

    private void runSideEffect(AnalysisSession session, String operation, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            log.warn("analysis_side_effect_failed sessionId={} operation={}", session.getSessionId(), operation, ex);
        }
    }
}
