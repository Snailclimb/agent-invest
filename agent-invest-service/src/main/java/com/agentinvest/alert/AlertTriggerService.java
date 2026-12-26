package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertDeliveryLogEntity;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.notification.NotificationDeliveryResult;
import com.agentinvest.notification.NotificationDispatchReport;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertTriggerService {

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final AlertRuleService alertRuleService;
    private final AlertEventService alertEventService;
    private final AlertDeliveryLogService alertDeliveryLogService;
    private final Clock clock;

    @Transactional(rollbackFor = Exception.class)
    public Optional<AlertTriggerResult> createTriggeredEvent(
            AlertRuleEntity rule, BigDecimal currentValue, String title, String message, String severity) {
        LocalDateTime now = now();
        if (!rule.isEligibleToTrigger(now)) {
            return Optional.empty();
        }

        if (!alertRuleService.markTriggeredIfEligible(rule, currentValue, now)) {
            log.debug("alert_trigger_skipped_concurrent ruleId={} stockCode={}",
                    rule.getId(), rule.getStockCode());
            return Optional.empty();
        }
        rule.setTriggered(!Boolean.TRUE.equals(rule.getRepeatable()));
        rule.setTriggeredAt(now);
        rule.setTriggeredValue(currentValue);

        AlertEventEntity event = new AlertEventEntity();
        event.setRuleId(rule.getId());
        event.setUserId(rule.getUserId());
        event.setStockCode(rule.getStockCode());
        event.setStockName(rule.getStockName());
        event.setRuleType(rule.getRuleType());
        event.setTitle(title);
        event.setMessage(message);
        event.setCurrentValue(currentValue);
        event.setThresholdValue(rule.getTargetValue());
        event.setSeverity(severity);
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        event.setInitialDeliveryPending(true);
        event.setDeliveryRetryCount(0);
        alertEventService.save(event);
        return Optional.of(new AlertTriggerResult(rule, event));
    }

    /** 写入一轮投递的收尾结果，日志按报告全量写入。 */
    @Transactional(rollbackFor = Exception.class)
    public void recordDeliveryResult(AlertEventEntity event, NotificationDispatchReport deliveryReport) {
        finalizeDelivery(event, deliveryReport, deliveryReport.success(), deliveryReport.deliveries());
    }

    /**
     * 写入一轮投递的收尾结果。SENT 已由 {@link #recordChannelSent} 在渠道成功时逐条落库，
     * 这里只补写失败和跳过日志，不重复写 SENT。
     *
     * @param delivered 本轮结束后是否视为已投递。渠道历史里已有成功且本轮没有失败时同样传 true，
     *                  用来收尾“全部成功后、事件状态更新前崩溃”的事件，且不补造成功日志。
     */
    @Transactional(rollbackFor = Exception.class)
    public void recordDeliveryResult(
            AlertEventEntity event, NotificationDispatchReport deliveryReport, boolean delivered) {
        finalizeDelivery(event, deliveryReport, delivered, deliveryReport.deliveries().stream()
                .filter(result -> !result.success())
                .toList());
    }

    private void finalizeDelivery(
            AlertEventEntity event,
            NotificationDispatchReport deliveryReport,
            boolean delivered,
            List<NotificationDeliveryResult> results) {
        if (!alertEventService.lockDeliveryAttempt(event)) {
            throw new OptimisticLockingFailureException("告警投递已被其他执行者接管");
        }
        saveDeliveryLogs(event.getRuleId(), event, results);
        if (delivered) {
            event.setDelivered(true);
            event.setDeliveredAt(now());
            event.setDeliveryRetryable(false);
            event.setNextDeliveryRetryAt(null);
            alertEventService.updateById(event);
        } else if (!deliveryReport.hasFailures()) {
            event.setDeliveryRetryable(false);
            event.setNextDeliveryRetryAt(null);
            alertEventService.updateById(event);
        }
    }

    /**
     * 渠道成功后立即单独落库一条 SENT 日志，不更新事件状态。
     * 使用独立事务，只覆盖加锁校验和这一次写入，不会跨渠道网络调用持有数据库事务。
     * 加锁校验失败说明投递已被其他执行者接管，抛出乐观锁冲突；日志未写入时同样抛出异常，让调用方停止后续发送。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void recordChannelSent(AlertEventEntity event, NotificationDeliveryResult result) {
        if (!alertEventService.lockDeliveryAttempt(event)) {
            throw new OptimisticLockingFailureException("告警投递已被其他执行者接管");
        }
        if (!alertDeliveryLogService.save(buildDeliveryLog(event.getRuleId(), event, result, now()))) {
            throw new IllegalStateException("告警渠道成功记录未能落库");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public AlertEventEntity recordMonitoringEvent(
            Long userId,
            String stockCode,
            String stockName,
            String ruleType,
            String title,
            String message,
            String severity,
            NotificationDispatchReport deliveryReport) {
        boolean delivered = deliveryReport != null && deliveryReport.success();
        LocalDateTime now = now();

        AlertEventEntity event = new AlertEventEntity();
        event.setUserId(userId);
        event.setStockCode(stockCode);
        event.setStockName(stockName);
        event.setRuleType(ruleType);
        event.setTitle(title);
        event.setMessage(message);
        event.setSeverity(severity);
        event.setDelivered(delivered);
        event.setDeliveredAt(delivered ? now : null);
        event.setDeliveryRetryable(false);
        event.setDeliveryRetryCount(0);
        alertEventService.save(event);

        if (deliveryReport != null) {
            saveDeliveryLogs(null, event, deliveryReport.deliveries());
        }
        return event;
    }

    private void saveDeliveryLogs(
            Long ruleId, AlertEventEntity event, List<NotificationDeliveryResult> results) {
        if (results.isEmpty()) {
            return;
        }
        LocalDateTime now = now();
        List<AlertDeliveryLogEntity> logs = new ArrayList<>();
        for (NotificationDeliveryResult result : results) {
            logs.add(buildDeliveryLog(ruleId, event, result, now));
        }
        alertDeliveryLogService.saveBatch(logs);
    }

    private AlertDeliveryLogEntity buildDeliveryLog(
            Long ruleId, AlertEventEntity event, NotificationDeliveryResult result, LocalDateTime now) {
        AlertDeliveryLogEntity log = new AlertDeliveryLogEntity();
        log.setEventId(event.getId());
        log.setRuleId(ruleId);
        log.setUserId(event.getUserId());
        log.setStockCode(event.getStockCode());
        log.setChannelId(result.channelId());
        log.setStatus(result.status());
        log.setAttempts(result.attempts());
        log.setErrorMessage(result.errorMessage());
        log.setDeliveredAt(result.success() ? now : null);
        return log;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock.withZone(MARKET_ZONE));
    }

    public record AlertTriggerResult(AlertRuleEntity rule, AlertEventEntity event) {}
}
