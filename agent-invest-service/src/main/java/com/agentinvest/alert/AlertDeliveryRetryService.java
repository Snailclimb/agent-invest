package com.agentinvest.alert;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;

import com.agentinvest.alert.AlertDeliveryLogService.ChannelDeliveryState;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.notification.NotificationDeliveryResult;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.notification.NotificationDispatchReport;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 为规则告警提供有上限的持久化补偿。
 * 每个渠道成功后立即单独落库：后续渠道故障、进程退出或最终事件更新失败都不会丢失成功记录，补偿时也不再重发这些渠道。
 * 该链路仍采用至少一次投递：渠道结果不明确或进程在渠道返回成功后、成功记录落库前崩溃时仍可能产生重复通知。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertDeliveryRetryService {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    /** 分发器整体异常时写入投递日志的虚拟渠道 ID，不对应真实通知渠道。 */
    private static final String DISPATCHER_CHANNEL_ID = "dispatcher";

    private final AlertEventService alertEventService;
    private final AlertTriggerService alertTriggerService;
    private final NotificationDispatcher notificationDispatcher;
    private final AlertDeliveryLogService alertDeliveryLogService;
    private final NotificationProperties notificationProperties;
    private final Clock clock;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    private MeterRegistry metrics;

    @PostConstruct
    public void registerMetrics() {
        metrics = meterRegistryProvider.getIfAvailable();
        if (metrics != null) {
            for (String outcome : List.of("success", "failure", "exhausted", "conflict")) {
                metrics.counter("agentinvest.alert.delivery.retry", "outcome", outcome);
            }
        }
    }

    /** First attempts use the same durable claim as retries, including when recovery is disabled. */
    @Scheduled(scheduler = "batchTaskScheduler", fixedDelayString = "${app.notification.first-delivery-poll-ms:1000}")
    public void deliverPendingEvents() {
        var recovery = notificationProperties.getAlertRecovery();
        for (var event : alertEventService.listPendingFirstDeliveries(recovery.getBatchSize())) {
            if (Thread.currentThread().isInterrupted()) {
                log.warn("alert_delivery_stopped_interrupted phase=initial nextEventId={}", event.getId());
                break;
            }
            retryOne(event, recovery, Math.max(1, recovery.getMaxAttempts()));
        }
    }

    @Scheduled(scheduler = "batchTaskScheduler", fixedDelayString = "${app.notification.alert-recovery.scan-delay-ms:60000}")
    public void retryPendingDeliveries() {
        var observation = observations == null ? null : observations.start(Signal.DELIVERY_RETRY);
        Outcome status = Outcome.SUCCESS;
        try {
            NotificationProperties.AlertRecoveryProperties recovery = notificationProperties.getAlertRecovery();
            if (!recovery.isEnabled()) {
                status = Outcome.SKIPPED;
                return;
            }

            int maxRedeliveryAttempts = Math.max(recovery.getMaxAttempts(), 1);
            int batchSize = Math.clamp(recovery.getBatchSize(), 1, 500);
            long initialDelayMs = Math.max(recovery.getInitialDelayMs(), 1_000L);
            LocalDateTime now = now();
            List<AlertEventEntity> events = alertEventService.listDueDeliveryRetries(
                    now,
                    now.minus(Duration.ofMillis(initialDelayMs)),
                    maxRedeliveryAttempts,
                    batchSize
            );
            for (AlertEventEntity event : events) {
                if (Thread.currentThread().isInterrupted()) {
                    log.warn("alert_delivery_stopped_interrupted phase=retry nextEventId={}", event.getId());
                    break;
                }
                retryOne(event, recovery, maxRedeliveryAttempts);
            }

        } catch (RuntimeException error) {
            status = Outcome.FAILED;
            throw error;
        } finally {
            if (observation != null) observation.finish(status);
        }
    }

    private void retryOne(
            AlertEventEntity event,
            NotificationProperties.AlertRecoveryProperties recovery,
            int maxRedeliveryAttempts) {
        boolean first = Boolean.TRUE.equals(event.getInitialDeliveryPending());
        long leaseDurationMs = Math.max(recovery.getLeaseDurationMs(), 1_000L);
        try {
            if (!alertEventService.claimDeliveryRetry(
                    event, now().plus(Duration.ofMillis(leaseDurationMs)), maxRedeliveryAttempts)) {
                return;
            }

            // 首发没有历史，不读日志但同样逐条记录成功；补偿读取该事件日志，已成功渠道一律不再发送。
            ChannelDeliveryState history = event.getDeliveryRetryCount() == 0
                    ? ChannelDeliveryState.EMPTY
                    : alertDeliveryLogService.loadChannelDeliveryState(event.getId());
            Set<String> sentChannelIds = history.sentChannelIds();
            NotificationDispatchReport report = dispatch(event, retryTargets(history), sentChannelIds);
            // 已有成功且本轮没有失败（包括全部成功后、事件状态更新前崩溃）同样按已投递收尾，不补造成功日志。
            boolean delivered = report.success() || (!report.hasFailures() && !sentChannelIds.isEmpty());
            alertTriggerService.recordDeliveryResult(event, report, delivered);
            if (delivered) {
                increment(first, "success");
                log.info("alert_delivery_retry_succeeded eventId={} ruleId={} attempt={}",
                        event.getId(), event.getRuleId(), event.getDeliveryRetryCount());
                return;
            }
            if (!report.hasFailures()) {
                log.info("alert_delivery_retry_stopped eventId={} ruleId={} reason=not_retryable",
                        event.getId(), event.getRuleId());
                return;
            }

            int retryCount = event.getDeliveryRetryCount();
            if (retryCount >= maxRedeliveryAttempts) {
                if (!alertEventService.rescheduleDeliveryRetry(event, null, false)) {
                    recordStateConflict(first, event, "exhausted");
                    return;
                }
                increment(first, "exhausted");
                log.error("alert_delivery_retry_exhausted eventId={} ruleId={} attempts={}",
                        event.getId(), event.getRuleId(), retryCount);
                return;
            }

            LocalDateTime nextRetryAt = now().plus(Duration.ofMillis(backoffDelayMs(recovery, retryCount)));
            if (!alertEventService.rescheduleDeliveryRetry(event, nextRetryAt, true)) {
                recordStateConflict(first, event, "rescheduled");
                return;
            }
            increment(first, "failure");
            log.warn("alert_delivery_retry_rescheduled eventId={} ruleId={} attempt={} nextRetryAt={}",
                    event.getId(), event.getRuleId(), retryCount, nextRetryAt);
        } catch (OptimisticLockingFailureException e) {
            recordStateConflict(first, event, "record_result");
        } catch (RuntimeException e) {
            increment(first, "failure");
            log.error("alert_delivery_retry_failed eventId={} ruleId={} attempt={}",
                    event.getId(), event.getRuleId(), event.getDeliveryRetryCount(), e);
        }
    }

    /**
     * 补发目标沿用上轮精确规则，并排除所有已成功渠道：
     * 剔除 dispatcher 后仍有具体失败渠道时只发这些（排除已成功后即使为空集也不回退，不去广播其他渠道），
     * 没有具体失败渠道时才回退全渠道，由分发器按 sentChannelIds 跳过已成功渠道。
     * dispatcher 是分发器整体异常的虚拟渠道而非真实渠道：它与具体失败渠道并存时，具体失败渠道才是精确的补发范围，
     * 若据此回退全渠道会扩大补发范围；只剩它时才回退全渠道。
     */
    private Set<String> retryTargets(ChannelDeliveryState history) {
        Set<String> concreteFailedChannelIds = new HashSet<>(history.latestFailedChannelIds());
        concreteFailedChannelIds.remove(DISPATCHER_CHANNEL_ID);
        if (concreteFailedChannelIds.isEmpty()) {
            return null;
        }
        concreteFailedChannelIds.removeAll(history.sentChannelIds());
        return concreteFailedChannelIds;
    }

    private NotificationDispatchReport dispatch(
            AlertEventEntity event, Set<String> targetChannelIds, Set<String> sentChannelIds) {
        NotificationEvent notificationEvent = new NotificationEvent(
                event.getUserId(),
                "alert-" + event.getId(),
                event.getStockCode(),
                event.getStockName(),
                "ALERT",
                event.getMessage(),
                event.getTitle(),
                event.getCreatedAt() == null ? now() : event.getCreatedAt()
        );
        try {
            // 分发器在每个渠道成功后、发送下一渠道前同步回调，先把这条成功记录落库。
            return notificationDispatcher.dispatchDetailed(
                    notificationEvent, targetChannelIds, sentChannelIds,
                    delivery -> recordChannelSent(event, delivery));
        } catch (ChannelSentRecordFailure e) {
            // 成功记录落库失败（乐观锁冲突或持久化异常）：原样上抛停止处理，不能转译成 dispatcher 失败。
            throw e.recordFailure();
        } catch (RuntimeException e) {
            log.error("alert_delivery_retry_dispatch_failed eventId={} ruleId={}",
                    event.getId(), event.getRuleId(), e);
            return new NotificationDispatchReport(List.of(
                    NotificationDeliveryResult.failed(DISPATCHER_CHANNEL_ID, 0, "dispatcher_exception")
            ));
        }
    }

    private void recordChannelSent(AlertEventEntity event, NotificationDeliveryResult delivery) {
        try {
            alertTriggerService.recordChannelSent(event, delivery);
        } catch (RuntimeException e) {
            throw new ChannelSentRecordFailure(e);
        }
    }

    /** 成功回调落库失败的标记，用来把回调异常与分发器自身异常区分开。 */
    private static final class ChannelSentRecordFailure extends RuntimeException {
        ChannelSentRecordFailure(RuntimeException cause) {
            super(null, cause, false, false);
        }

        RuntimeException recordFailure() {
            return (RuntimeException) getCause();
        }
    }

    private long backoffDelayMs(
            NotificationProperties.AlertRecoveryProperties recovery, int retryCount) {
        double multiplier = Math.max(recovery.getBackoffMultiplier(), 1D);
        double calculated = Math.max(recovery.getInitialDelayMs(), 1_000L)
                * Math.pow(multiplier, Math.max(retryCount - 1, 0));
        return Math.min((long) calculated, Math.max(recovery.getMaxDelayMs(), 1_000L));
    }

    private void recordStateConflict(boolean first, AlertEventEntity event, String intendedState) {
        increment(first, "conflict");
        log.warn("alert_delivery_retry_state_conflict eventId={} ruleId={} attempt={} intendedState={}",
                event.getId(), event.getRuleId(), event.getDeliveryRetryCount(), intendedState);
    }

    private void increment(boolean first, String outcome) {
        if (metrics != null) {
            String name = first ? "agentinvest.alert.delivery.initial" : "agentinvest.alert.delivery.retry";
            metrics.counter(name, "outcome", outcome).increment();
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock.withZone(MARKET_ZONE));
    }
}
