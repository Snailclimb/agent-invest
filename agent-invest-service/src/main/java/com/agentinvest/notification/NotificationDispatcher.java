package com.agentinvest.notification;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;

import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

@Slf4j
@Component
public class NotificationDispatcher {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    /** 启用检查抛出异常时，写入该渠道失败结果的固定错误码。 */
    private static final String ENABLED_CHECK_FAILED = "channel_enabled_check_failed";
    /** 退避等待被中断时，写入当前渠道失败结果的固定错误码。 */
    private static final String INTERRUPTED = "interrupted";
    /** 线程已处于中断状态时，尚未发送的剩余已启用渠道写入的固定错误码。 */
    private static final String INTERRUPTED_BEFORE_SEND = "interrupted_before_send";
    private static final Consumer<NotificationDeliveryResult> NOOP_ON_SENT = delivery -> { };

    private final List<NotificationChannel> channels;
    private final NotificationProperties globalDefaults;
    private final NotificationConfigPersistenceService configPersistenceService;

    public NotificationDispatcher(List<NotificationChannel> channels,
                                  NotificationProperties globalDefaults,
                                  NotificationConfigPersistenceService configPersistenceService) {
        this.channels = channels;
        this.globalDefaults = globalDefaults;
        this.configPersistenceService = configPersistenceService;
    }

    public boolean dispatch(NotificationEvent event) {
        return dispatchDetailed(event).success();
    }

    public NotificationDispatchReport dispatchDetailed(NotificationEvent event) {
        return dispatchDetailed(event, null);
    }

    /**
     * 分发通知。targetChannelIds 为 null 时发送全部已启用渠道；非 null 时只处理指定渠道。
     */
    public NotificationDispatchReport dispatchDetailed(
            NotificationEvent event, Set<String> targetChannelIds) {
        return dispatchDetailed(event, targetChannelIds, Set.of(), NOOP_ON_SENT);
    }

    /**
     * 供持久化补偿使用的分发。
     * succeededChannelIds 是历史上已成功的渠道，一律不再调用：不做启用检查、不发送、不产生结果。
     * 每个渠道新成功后，在处理下一渠道前同步回调 onSent；回调异常原样抛出，停止后续渠道发送。
     */
    public NotificationDispatchReport dispatchDetailed(
            NotificationEvent event,
            Set<String> targetChannelIds,
            Set<String> succeededChannelIds,
            Consumer<NotificationDeliveryResult> onSent) {
        var observation = observations == null ? null : observations.start(Signal.DELIVERY);
        Outcome status = Outcome.FAILED;
        try {
            var report = dispatchObserved(
                    event,
                    targetChannelIds,
                    succeededChannelIds == null ? Set.of() : succeededChannelIds,
                    onSent == null ? NOOP_ON_SENT : onSent);
            status = report.hasFailures() ? (report.deliveries().stream().anyMatch(NotificationDeliveryResult::success)
                    ? Outcome.PARTIAL : Outcome.FAILED) : report.success() ? Outcome.SUCCESS : Outcome.SKIPPED;
            return report;
        } finally {
            if (observation != null) observation.finish(status);
        }
    }

    private NotificationDispatchReport dispatchObserved(
            NotificationEvent event,
            Set<String> targetChannelIds,
            Set<String> succeededChannelIds,
            Consumer<NotificationDeliveryResult> onSent) {
        List<NotificationDeliveryResult> deliveries = new ArrayList<>();
        Set<String> pendingTargets = targetChannelIds == null
                ? null
                : new LinkedHashSet<>(targetChannelIds);
        if (pendingTargets != null) {
            pendingTargets.removeAll(succeededChannelIds);
            if (pendingTargets.isEmpty()) {
                return new NotificationDispatchReport(deliveries);
            }
        } else if (!succeededChannelIds.isEmpty()
                && channels.stream().allMatch(channel -> alreadySucceeded(channel.getChannelId(), succeededChannelIds))) {
            // 全渠道兜底但现存渠道都已成功：不读取用户配置直接返回空报告，
            // 避免配置加载异常让这类事件始终无法收尾。
            return new NotificationDispatchReport(deliveries);
        }
        // 从数据库加载用户级通知配置
        NotificationProperties userProps = configPersistenceService.buildProperties(event.userId());
        if (userProps == null || !userProps.isEnabled()) {
            log.debug("notification_skipped userId={} reason=no_config_or_disabled", event.userId());
            deliveries.add(NotificationDeliveryResult.skipped("dispatcher", "no_config_or_disabled"));
            return new NotificationDispatchReport(deliveries);
        }

        for (NotificationChannel channel : channels) {
            String channelId = channel.getChannelId();
            if (pendingTargets != null && !pendingTargets.remove(channelId)) {
                continue;
            }
            if (alreadySucceeded(channelId, succeededChannelIds)) {
                continue;
            }
            boolean enabled;
            try {
                enabled = channel.isEnabled(userProps);
            } catch (RuntimeException e) {
                // 启用检查异常只记为该渠道失败，不影响其他渠道的结果；只记异常类型，不打印可能含凭据的堆栈。
                log.warn("notification_channel_enabled_check_failed channelId={} userId={} errorType={}",
                        channelId, event.userId(), e.getClass().getName());
                deliveries.add(NotificationDeliveryResult.failed(channelId, 0, ENABLED_CHECK_FAILED));
                continue;
            }
            if (!enabled) {
                log.debug("notification_channel_skipped channelId={} userId={}", channelId, event.userId());
                deliveries.add(NotificationDeliveryResult.skipped(channelId, "channel_disabled"));
                continue;
            }
            if (Thread.currentThread().isInterrupted()) {
                log.warn("notification_interrupted_before_send channelId={} userId={}", channelId, event.userId());
                deliveries.add(NotificationDeliveryResult.failed(channelId, 0, INTERRUPTED_BEFORE_SEND));
                continue;
            }
            NotificationDeliveryResult delivery = sendWithRetry(channel, channelId, event, userProps);
            deliveries.add(delivery);
            if (delivery.success()) {
                // 回调放在发送重试与渠道异常捕获之外：成功记录落库失败必须原样抛出，停止后续渠道发送。
                onSent.accept(delivery);
            }
        }
        if (pendingTargets != null) {
            pendingTargets.forEach(channelId -> deliveries.add(
                    NotificationDeliveryResult.skipped(channelId, "channel_unavailable")));
        }
        return new NotificationDispatchReport(deliveries);
    }

    /** 历史已成功的渠道一律不再调用；channelId 为 null 的渠道不视为已成功。 */
    private static boolean alreadySucceeded(String channelId, Set<String> succeededChannelIds) {
        return channelId != null && succeededChannelIds.contains(channelId);
    }

    @SuppressWarnings("BusyWait")
    private NotificationDeliveryResult sendWithRetry(NotificationChannel channel, String channelId,
                                                     NotificationEvent event, NotificationProperties props) {
        NotificationProperties.RetryProperties retry = globalDefaults.getRetry();
        int attempts = 0;
        long delay = retry.getBackoffDelay();
        NotificationResult lastResult = null;

        while (attempts < retry.getMaxAttempts()) {
            attempts++;
            try {
                lastResult = channel.send(event, props);
                if (lastResult != null && lastResult.success()) {
                    log.info("notification_sent channelId={} userId={} sessionId={}",
                            channelId, event.userId(), event.sessionId());
                    return NotificationDeliveryResult.sent(channelId, attempts);
                }
            } catch (Exception e) {
                log.warn("notification_send_exception channelId={} userId={} attempt={}/{}",
                        channelId, event.userId(), attempts, retry.getMaxAttempts(), e);
                lastResult = NotificationResult.fail(channelId, e.getMessage());
            }

            if (attempts < retry.getMaxAttempts()) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("notification_interrupted channelId={} userId={} attempts={}",
                            channelId, event.userId(), attempts);
                    return NotificationDeliveryResult.failed(channelId, attempts, INTERRUPTED);
                }
                delay = (long) (delay * retry.getBackoffMultiplier());
            }
        }

        String errorMessage = lastResult == null ? "unknown_error" : lastResult.errorMessage();
        log.error("notification_failed_after_retries channelId={} userId={} sessionId={} attempts={} error={}",
                channelId, event.userId(), event.sessionId(), attempts, errorMessage);
        return NotificationDeliveryResult.failed(channelId, attempts, errorMessage);
    }
}
