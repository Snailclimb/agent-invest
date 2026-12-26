package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertDeliveryLogEntity;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.notification.NotificationDeliveryResult;
import com.agentinvest.notification.NotificationDispatchReport;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlertTriggerServiceTest {

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2025, 5, 7, 10, 0);
    private static final Instant NOW_INSTANT = NOW.atZone(MARKET_ZONE).toInstant();

    @Mock
    private AlertRuleService alertRuleService;

    @Mock
    private AlertEventService alertEventService;

    @Mock
    private AlertDeliveryLogService alertDeliveryLogService;

    @Test
    @DisplayName("records watchlist monitoring event with delivery logs")
    void recordMonitoringEvent_savesEventAndDeliveryLogs() {
        AlertTriggerService service = service();
        doAnswer(invocation -> {
            AlertEventEntity event = invocation.getArgument(0);
            event.setId(100L);
            return true;
        }).when(alertEventService).save(any(AlertEventEntity.class));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1),
                NotificationDeliveryResult.skipped("wecom", "channel_disabled")
        ));

        AlertEventEntity event = service.recordMonitoringEvent(
                1L,
                "WATCHLIST",
                "自选股",
                "WATCHLIST_RISK_SCAN",
                "自选股开盘前风险扫描",
                "暂无明显风险信号",
                "INFO",
                report
        );

        assertThat(event.getId()).isEqualTo(100L);
        assertThat(event.getDelivered()).isTrue();
        assertThat(event.getDeliveredAt()).isNotNull();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AlertDeliveryLogEntity>> logsCaptor = ArgumentCaptor.forClass(List.class);
        verify(alertDeliveryLogService).saveBatch(logsCaptor.capture());
        assertThat(logsCaptor.getValue()).hasSize(2);
        assertThat(logsCaptor.getValue().get(0)).satisfies(log -> {
            assertThat(log.getEventId()).isEqualTo(100L);
            assertThat(log.getRuleId()).isNull();
            assertThat(log.getUserId()).isEqualTo(1L);
            assertThat(log.getStockCode()).isEqualTo("WATCHLIST");
            assertThat(log.getChannelId()).isEqualTo("feishu");
            assertThat(log.getStatus()).isEqualTo("SENT");
            assertThat(log.getAttempts()).isEqualTo(1);
            assertThat(log.getDeliveredAt()).isNotNull();
        });
        assertThat(logsCaptor.getValue().get(1)).satisfies(log -> {
            assertThat(log.getChannelId()).isEqualTo("wecom");
            assertThat(log.getStatus()).isEqualTo("SKIPPED");
            assertThat(log.getErrorMessage()).isEqualTo("channel_disabled");
            assertThat(log.getDeliveredAt()).isNull();
        });
    }

    @Test
    @DisplayName("records monitoring event without delivery logs when report is null")
    void recordMonitoringEvent_nullReport_savesEventOnly() {
        AlertTriggerService service = service();

        AlertEventEntity event = service.recordMonitoringEvent(
                1L,
                "WATCHLIST",
                "自选股",
                "WATCHLIST_DAILY_REPORT",
                "自选股收盘日报",
                "日报摘要",
                "INFO",
                null
        );

        assertThat(event.getDelivered()).isFalse();
        assertThat(event.getDeliveredAt()).isNull();
        verify(alertEventService).save(event);
        verify(alertDeliveryLogService, never()).saveBatch(any());
    }

    @Test
    @DisplayName("keeps rule metadata when recording regular alert delivery")
    void recordDeliveryResult_regularAlert_keepsRuleMetadata() {
        AlertTriggerService service = service();
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setId(7L);
        rule.setUserId(1L);
        rule.setStockCode("sh600519");
        rule.setTargetValue(new BigDecimal("1800"));
        AlertEventEntity event = new AlertEventEntity();
        event.setId(100L);
        event.setRuleId(rule.getId());
        event.setUserId(rule.getUserId());
        event.setStockCode(rule.getStockCode());
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1)
        ));

        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);
        service.recordDeliveryResult(event, report);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AlertDeliveryLogEntity>> logsCaptor = ArgumentCaptor.forClass(List.class);
        verify(alertDeliveryLogService).saveBatch(logsCaptor.capture());
        assertThat(logsCaptor.getValue()).singleElement().satisfies(log -> {
            assertThat(log.getEventId()).isEqualTo(100L);
            assertThat(log.getRuleId()).isEqualTo(7L);
            assertThat(log.getUserId()).isEqualTo(1L);
            assertThat(log.getStockCode()).isEqualTo("sh600519");
            assertThat(log.getChannelId()).isEqualTo("feishu");
            assertThat(log.getStatus()).isEqualTo("SENT");
        });
        verify(alertEventService).updateById(event);
        assertThat(event.getDelivered()).isTrue();
        assertThat(event.getDeliveredAt()).isNotNull();
        assertThat(event.getDeliveryRetryable()).isFalse();
        assertThat(event.getNextDeliveryRetryAt()).isNull();
    }

    @Test
    @DisplayName("saves a channel success on its own without updating the event")
    void recordChannelSent_lockOwned_savesSingleSentLogOnly() {
        AlertTriggerService service = service();
        AlertEventEntity event = pendingDeliveryEvent();
        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);
        when(alertDeliveryLogService.save(any(AlertDeliveryLogEntity.class))).thenReturn(true);

        service.recordChannelSent(event, NotificationDeliveryResult.sent("feishu", 2));

        ArgumentCaptor<AlertDeliveryLogEntity> logCaptor = ArgumentCaptor.forClass(AlertDeliveryLogEntity.class);
        verify(alertDeliveryLogService).save(logCaptor.capture());
        assertThat(logCaptor.getValue()).satisfies(log -> {
            assertThat(log.getEventId()).isEqualTo(100L);
            assertThat(log.getChannelId()).isEqualTo("feishu");
            assertThat(log.getStatus()).isEqualTo("SENT");
            assertThat(log.getAttempts()).isEqualTo(2);
            assertThat(log.getDeliveredAt()).isEqualTo(NOW);
        });
        verify(alertDeliveryLogService, never()).saveBatch(any());
        verify(alertEventService, never()).updateById(event);
        assertThat(event.getDelivered()).isFalse();
        assertThat(event.getDeliveryRetryable()).isTrue();
    }

    @Test
    @DisplayName("rejects the channel success record when the delivery attempt is no longer owned")
    void recordChannelSent_lockLost_throwsOptimisticLockingFailure() {
        AlertEventEntity event = pendingDeliveryEvent();
        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(false);

        assertThatThrownBy(() -> service().recordChannelSent(event, NotificationDeliveryResult.sent("feishu", 1)))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(alertDeliveryLogService, never()).save(any(AlertDeliveryLogEntity.class));
        verify(alertEventService, never()).updateById(event);
    }

    @Test
    @DisplayName("blocks further sending when the channel success record is not written")
    void recordChannelSent_saveRejected_throwsException() {
        AlertTriggerService service = service();
        AlertEventEntity event = pendingDeliveryEvent();
        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);
        when(alertDeliveryLogService.save(any(AlertDeliveryLogEntity.class))).thenReturn(false);

        assertThatThrownBy(() -> service.recordChannelSent(event, NotificationDeliveryResult.sent("feishu", 1)))
                .isInstanceOf(IllegalStateException.class);

        verify(alertEventService, never()).updateById(event);
    }

    @Test
    @DisplayName("writes every log, sent ones included, for the plain summary without recorded successes")
    void recordDeliveryResult_twoArgs_writesSentLogsToo() {
        AlertTriggerService service = service();
        AlertEventEntity event = pendingDeliveryEvent();
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1),
                NotificationDeliveryResult.failed("wecom", 3, "timeout")
        ));
        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);

        service.recordDeliveryResult(event, report);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AlertDeliveryLogEntity>> logsCaptor = ArgumentCaptor.forClass(List.class);
        verify(alertDeliveryLogService).saveBatch(logsCaptor.capture());
        assertThat(logsCaptor.getValue())
                .extracting(AlertDeliveryLogEntity::getChannelId)
                .containsExactly("feishu", "wecom");
        assertThat(logsCaptor.getValue())
                .extracting(AlertDeliveryLogEntity::getStatus)
                .containsExactly("SENT", "FAILED");
        verify(alertDeliveryLogService, never()).save(any(AlertDeliveryLogEntity.class));
    }

    @Test
    @DisplayName("records each channel success in an independent transaction")
    void recordChannelSent_runsInRequiresNewTransaction() throws NoSuchMethodException {
        Transactional transactional = AlertTriggerService.class
                .getMethod("recordChannelSent", AlertEventEntity.class, NotificationDeliveryResult.class)
                .getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }

    @Test
    @DisplayName("writes only failed and skipped logs in the final summary")
    void recordDeliveryResult_mixedResults_doesNotRewriteSentLogs() {
        AlertTriggerService service = service();
        AlertEventEntity event = pendingDeliveryEvent();
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1),
                NotificationDeliveryResult.failed("wecom", 3, "timeout"),
                NotificationDeliveryResult.skipped("dingtalk", "channel_disabled")
        ));
        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);

        service.recordDeliveryResult(event, report, false);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AlertDeliveryLogEntity>> logsCaptor = ArgumentCaptor.forClass(List.class);
        verify(alertDeliveryLogService).saveBatch(logsCaptor.capture());
        assertThat(logsCaptor.getValue())
                .extracting(AlertDeliveryLogEntity::getChannelId)
                .containsExactly("wecom", "dingtalk");
        assertThat(logsCaptor.getValue())
                .extracting(AlertDeliveryLogEntity::getStatus)
                .containsExactly("FAILED", "SKIPPED");
        verify(alertDeliveryLogService, never()).save(any(AlertDeliveryLogEntity.class));
        assertThat(event.getDelivered()).isFalse();
        assertThat(event.getDeliveryRetryable()).isTrue();
        verify(alertEventService, never()).updateById(event);
    }

    @Test
    @DisplayName("marks the event delivered without fabricating logs when successes were persisted earlier")
    void recordDeliveryResult_sentEarlierWithoutFailures_marksDelivered() {
        AlertTriggerService service = service();
        AlertEventEntity event = pendingDeliveryEvent();
        NotificationDispatchReport report = new NotificationDispatchReport(List.of());
        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);

        service.recordDeliveryResult(event, report, true);

        verify(alertDeliveryLogService, never()).save(any(AlertDeliveryLogEntity.class));
        verify(alertDeliveryLogService, never()).saveBatch(any());
        verify(alertEventService).updateById(event);
        assertThat(event.getDelivered()).isTrue();
        assertThat(event.getDeliveredAt()).isEqualTo(NOW);
        assertThat(event.getDeliveryRetryable()).isFalse();
        assertThat(event.getNextDeliveryRetryAt()).isNull();
    }

    @Test
    @DisplayName("stops persistent recovery when every delivery is skipped")
    void recordDeliveryResult_skippedDelivery_isNotRetryable() {
        AlertEventEntity event = new AlertEventEntity();
        event.setId(100L);
        event.setRuleId(7L);
        event.setUserId(1L);
        event.setStockCode("sh600519");
        event.setDeliveryRetryable(true);
        event.setDeliveryRetryCount(1);
        event.setNextDeliveryRetryAt(LocalDateTime.of(2025, 5, 7, 10, 5));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.skipped("dispatcher", "no_config_or_disabled")
        ));

        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);
        service().recordDeliveryResult(event, report);

        assertThat(event.getDelivered()).isNull();
        assertThat(event.getDeliveryRetryable()).isFalse();
        assertThat(event.getNextDeliveryRetryAt()).isNull();
        verify(alertEventService).updateById(event);
    }

    @Test
    @DisplayName("keeps persistent recovery active when one enabled channel fails")
    void recordDeliveryResult_partialFailure_remainsRetryable() {
        AlertEventEntity event = new AlertEventEntity();
        event.setId(100L);
        event.setRuleId(7L);
        event.setUserId(1L);
        event.setStockCode("sh600519");
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1),
                NotificationDeliveryResult.failed("wecom", 3, "timeout")
        ));

        when(alertEventService.lockDeliveryAttempt(event)).thenReturn(true);
        service().recordDeliveryResult(event, report);

        assertThat(event.getDelivered()).isFalse();
        assertThat(event.getDeliveredAt()).isNull();
        assertThat(event.getDeliveryRetryable()).isTrue();
        verify(alertEventService, never()).updateById(event);
    }

    @Test
    @DisplayName("uses the evaluated rule snapshot when claiming a trigger")
    void createTriggeredEvent_usesEvaluatedRuleSnapshot() {
        AlertTriggerService service = service();
        AlertRuleEntity evaluatedRule = eligibleRule(new BigDecimal("100"));
        when(alertRuleService.markTriggeredIfEligible(
                same(evaluatedRule), any(BigDecimal.class), any(LocalDateTime.class)))
                .thenReturn(true);

        Optional<AlertTriggerService.AlertTriggerResult> result = service.createTriggeredEvent(
                evaluatedRule,
                new BigDecimal("101"),
                "价格向上突破",
                "旧规则命中",
                "MEDIUM"
        );

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().rule()).isSameAs(evaluatedRule);
        assertThat(result.orElseThrow().event().getInitialDeliveryPending()).isTrue();
        assertThat(result.orElseThrow().event().getDeliveryRetryable()).isTrue();
        assertThat(result.orElseThrow().event().getDeliveryRetryCount()).isZero();
        verify(alertRuleService).markTriggeredIfEligible(
                same(evaluatedRule), any(BigDecimal.class), any(LocalDateTime.class));
        verify(alertRuleService, never()).getById(evaluatedRule.getId());
    }

    @Test
    @DisplayName("uses the market clock for expiry checks")
    void createTriggeredEvent_usesMarketClockForExpiry() {
        AlertRuleEntity rule = eligibleRule(new BigDecimal("100"));
        rule.setExpireAt(LocalDateTime.of(2025, 5, 7, 10, 1));
        when(alertRuleService.markTriggeredIfEligible(
                same(rule), any(BigDecimal.class), any(LocalDateTime.class)))
                .thenReturn(true);

        Optional<AlertTriggerService.AlertTriggerResult> result = service().createTriggeredEvent(
                rule,
                new BigDecimal("101"),
                "价格向上突破",
                "规则命中",
                "MEDIUM"
        );

        assertThat(result).isPresent();
    }

    private AlertTriggerService service() {
        return new AlertTriggerService(
                alertRuleService,
                alertEventService,
                alertDeliveryLogService,
                Clock.fixed(NOW_INSTANT, MARKET_ZONE)
        );
    }

    private AlertEventEntity pendingDeliveryEvent() {
        AlertEventEntity event = new AlertEventEntity();
        event.setId(100L);
        event.setRuleId(7L);
        event.setUserId(1L);
        event.setStockCode("sh600519");
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        event.setDeliveryRetryCount(1);
        return event;
    }

    private AlertRuleEntity eligibleRule(BigDecimal targetValue) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setId(7L);
        rule.setUserId(1L);
        rule.setStockCode("sh600519");
        rule.setStockName("贵州茅台");
        rule.setRuleType(AlertMonitorService.RULE_TYPE_PRICE);
        rule.setConditionType(AlertMonitorService.CONDITION_CROSS_UP);
        rule.setTargetValue(targetValue);
        rule.setEnabled(true);
        rule.setTriggered(false);
        rule.setRepeatable(false);
        rule.setUpdatedAt(LocalDateTime.of(2025, 5, 7, 9, 0));
        return rule;
    }
}
