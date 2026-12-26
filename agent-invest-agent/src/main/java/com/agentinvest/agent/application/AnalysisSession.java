package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AnalysisContext;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDateTime;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 分析会话
 * 管理单个分析任务的生命周期
 */
@Slf4j
@Getter
public class AnalysisSession {

    private final String sessionId;
    private final AnalysisContext context;
    /** Serializes persistence transitions separately from subscriber delivery. */
    private final Object transitionLock = new Object();
    /** Lifecycle state is published as one immutable volatile snapshot for cross-thread readers. */
    private volatile LifecycleSnapshot lifecycle = new LifecycleSnapshot(
            SessionStatus.CREATED, null, null, null);
    private final List<Consumer<AgentMessage>> subscribers = new CopyOnWriteArrayList<>();
    @Getter(lombok.AccessLevel.NONE)
    private final Deque<RetainedEvent> eventHistory = new ArrayDeque<>();
    @Getter(lombok.AccessLevel.NONE)
    private final Clock clock;
    @Getter(lombok.AccessLevel.NONE)
    private final int maxEvents;
    @Getter(lombok.AccessLevel.NONE)
    private final long maxCharacters;
    @Getter(lombok.AccessLevel.NONE)
    private final Duration retention;
    @Getter(lombok.AccessLevel.NONE)
    private long latestSequence;
    @Getter(lombok.AccessLevel.NONE)
    private long retainedCharacters;
    @Getter(lombok.AccessLevel.NONE)
    private boolean streamFinished;

    private record RetainedEvent(AgentMessage message, long storedAt, long characters) {}

    public AnalysisSession(AnalysisContext context) {
        this(context, 2048, 2_000_000, Duration.ofMinutes(15), Clock.systemUTC());
    }

    public AnalysisSession(AnalysisContext context, int maxEvents, long maxCharacters,
            Duration retention, Clock clock) {
        if (maxEvents < 1 || maxCharacters < 1 || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("分析事件缓存限制必须大于零");
        }
        this.sessionId = context.getSessionId();
        this.context = context;
        this.maxEvents = maxEvents;
        this.maxCharacters = maxCharacters;
        this.retention = retention;
        this.clock = clock;
    }

    /**
     * 开始会话
     */
    public synchronized void start() {
        this.lifecycle = new LifecycleSnapshot(SessionStatus.RUNNING, LocalDateTime.now(), null, null);
        log.info("analysis_session_started sessionId={}", sessionId);
    }

    /**
     * 完成会话
     */
    public synchronized void complete() {
        LifecycleSnapshot current = lifecycle;
        this.lifecycle = new LifecycleSnapshot(
                SessionStatus.COMPLETED, current.startedAt(), LocalDateTime.now(), null);
        log.info("analysis_session_completed sessionId={}", sessionId);
    }

    /**
     * 会话失败
     */
    public synchronized void fail(String errorMessage) {
        LifecycleSnapshot current = lifecycle;
        this.lifecycle = new LifecycleSnapshot(
                SessionStatus.FAILED, current.startedAt(), LocalDateTime.now(), errorMessage);
        // 状态变更本身不判断故障级别；异常由执行服务统一记录。
        log.info("analysis_session_failed sessionId={} message={}", sessionId, errorMessage);
    }

    public void cancel() {
        LifecycleSnapshot current = lifecycle;
        lifecycle = new LifecycleSnapshot(SessionStatus.CANCELLED, current.startedAt(), LocalDateTime.now(), null);
    }

    /**
     * 获取上下文
     */
    public AnalysisContext getContext() {
        return context;
    }

    /**
     * 添加订阅者
     */
    public synchronized void addSubscriber(Consumer<AgentMessage> subscriber) {
        subscribers.add(subscriber);
    }

    /** The same monitor serializes replay and publication, including the handoff to live events. */
    public synchronized boolean subscribeAndReplay(long afterSequence, Consumer<AgentMessage> subscriber) {
        validateReplayCursor(afterSequence);
        if (!streamFinished) subscribers.add(subscriber);
        for (RetainedEvent event : eventHistory) {
            if (event.message().getSequence() > afterSequence && !deliver(subscriber, event.message())) break;
        }
        return streamFinished;
    }

    public synchronized void validateReplayCursor(long afterSequence) {
        pruneHistory();
        if (afterSequence < 0 || afterSequence > latestSequence) {
            throw new IllegalArgumentException("无效的分析事件游标");
        }
        long firstAvailable = eventHistory.isEmpty() ? latestSequence + 1
                : eventHistory.getFirst().message().getSequence();
        if (afterSequence < firstAvailable - 1) {
            throw new ReplayExpiredException();
        }
    }

    public static final class ReplayExpiredException extends IllegalArgumentException {
        public ReplayExpiredException() {
            super("错过的消息已超出保留范围，无法完整续看；请稍后在分析记录中查看最终结果");
        }
    }

    /** Removes a disconnected or completed subscriber. */
    public void removeSubscriber(Consumer<AgentMessage> subscriber) {
        subscribers.remove(subscriber);
    }

    /**
     * 广播消息给所有订阅者
     */
    public synchronized void broadcast(AgentMessage message) {
        if (streamFinished || (getStatus() == SessionStatus.CANCELLED
                && message.getType() != AgentMessage.MessageType.SESSION_CANCELLED)) return;
        AgentMessage recorded = copyMessage(message);
        recorded.setSequence(++latestSequence);
        long characters = length(recorded.getContent()) + length(recorded.getPartialOutput())
                + length(recorded.getReasoningContent()) + length(recorded.getToolCalls());
        eventHistory.addLast(new RetainedEvent(recorded, clock.millis(), characters));
        retainedCharacters += characters;
        pruneHistory();
        streamFinished = recorded.getType() == AgentMessage.MessageType.SESSION_COMPLETE
                || recorded.getType() == AgentMessage.MessageType.SESSION_CANCELLED
                || (recorded.getType() == AgentMessage.MessageType.AGENT_ERROR && recorded.getRole() == null);
        for (Consumer<AgentMessage> subscriber : subscribers) deliver(subscriber, recorded);
        if (streamFinished) subscribers.clear();
    }

    private void pruneHistory() {
        long cutoff = clock.millis() - retention.toMillis();
        while (!eventHistory.isEmpty() && (eventHistory.size() > maxEvents
                || retainedCharacters > maxCharacters || eventHistory.getFirst().storedAt() <= cutoff)) {
            retainedCharacters -= eventHistory.removeFirst().characters();
        }
    }

    private static long length(String text) {
        return text == null ? 0 : text.length();
    }

    private static AgentMessage copyMessage(AgentMessage message) {
        AgentMessage copy = message.toBuilder().build();
        if (message.getResponseMeta() != null) {
            var meta = message.getResponseMeta();
            copy.setResponseMeta(AgentMessage.ResponseMeta.builder().finishReason(meta.getFinishReason())
                    .inputTokens(meta.getInputTokens()).outputTokens(meta.getOutputTokens()).build());
        }
        return copy;
    }

    private boolean deliver(Consumer<AgentMessage> subscriber, AgentMessage message) {
        try {
            subscriber.accept(copyMessage(message));
            return true;
        } catch (RuntimeException ex) {
            subscribers.remove(subscriber);
            log.warn("analysis_session_broadcast_failed sessionId={} type={}", sessionId, ex.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * 获取执行时长（毫秒）
     */
    public Long getDuration() {
        return getDuration(lifecycle);
    }

    public Long getDuration(LifecycleSnapshot snapshot) {
        if (snapshot.startedAt() == null) {
            return 0L;
        }
        LocalDateTime end = snapshot.completedAt() != null ? snapshot.completedAt() : LocalDateTime.now();
        return java.time.Duration.between(snapshot.startedAt(), end).toMillis();
    }

    public SessionStatus getStatus() {
        return lifecycle.status();
    }

    public LocalDateTime getStartedAt() {
        return lifecycle.startedAt();
    }

    public LocalDateTime getCompletedAt() {
        return lifecycle.completedAt();
    }

    public String getErrorMessage() {
        return lifecycle.errorMessage();
    }

    public LifecycleSnapshot getLifecycleSnapshot() {
        return lifecycle;
    }

    public record LifecycleSnapshot(
            SessionStatus status,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            String errorMessage) {
    }

    /**
     * 会话状态
     */
    public enum SessionStatus {
        CREATED,
        RUNNING,
        COMPLETED,
        FAILED,
        CANCELLED
    }
}
