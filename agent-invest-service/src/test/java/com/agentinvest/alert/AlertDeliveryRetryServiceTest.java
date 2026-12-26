package com.agentinvest.alert;

import com.agentinvest.alert.AlertDeliveryLogService.ChannelDeliveryState;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.notification.NotificationDeliveryResult;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.notification.NotificationDispatchReport;
import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlertDeliveryRetryServiceTest {

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2025, 5, 7, 10, 0);
    private static final Instant NOW_INSTANT = NOW.atZone(MARKET_ZONE).toInstant();

    @Mock
    private AlertEventService alertEventService;
    @Mock
    private AlertTriggerService alertTriggerService;
    @Mock
    private NotificationDispatcher notificationDispatcher;
    @Mock
    private AlertDeliveryLogService alertDeliveryLogService;
    @Mock
    private ObjectProvider<MeterRegistry> meterRegistryProvider;

    private NotificationProperties properties;
    private AlertDeliveryRetryService service;

    @BeforeEach
    void setUp() {
        properties = new NotificationProperties();
        properties.getAlertRecovery().setEnabled(true);
        properties.getAlertRecovery().setMaxAttempts(3);
        properties.getAlertRecovery().setInitialDelayMs(60_000);
        properties.getAlertRecovery().setBackoffMultiplier(2.0);
        properties.getAlertRecovery().setMaxDelayMs(900_000);
        properties.getAlertRecovery().setLeaseDurationMs(300_000);
        properties.getAlertRecovery().setBatchSize(50);
        service = new AlertDeliveryRetryService(
                alertEventService,
                alertTriggerService,
                notificationDispatcher,
                alertDeliveryLogService,
                properties,
                Clock.fixed(NOW_INSTANT, MARKET_ZONE),
                meterRegistryProvider
        );
    }

    @Test
    void firstAttemptStillRunsWithRecoveryDisabled() {
        properties.getAlertRecovery().setEnabled(false);
        AlertEventEntity event = firstDeliveryEvent();
        NotificationDeliveryResult feishuSent = NotificationDeliveryResult.sent("feishu", 1);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(feishuSent));
        givenDispatchReturns(report);

        service.deliverPendingEvents();

        verifyDispatchedTo(null, Set.of());
        verify(alertTriggerService).recordChannelSent(event, feishuSent);
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
        verify(alertDeliveryLogService, never()).loadChannelDeliveryState(any());
    }

    @Test
    void firstAttemptPersistsEachChannelSuccessBeforeFinalSummary() {
        AlertEventEntity event = firstDeliveryEvent();
        NotificationDeliveryResult feishuSent = NotificationDeliveryResult.sent("feishu", 1);
        NotificationDeliveryResult wecomSent = NotificationDeliveryResult.sent("wecom", 1);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(feishuSent, wecomSent));
        givenDispatchReturns(report);

        service.deliverPendingEvents();

        InOrder inOrder = inOrder(alertTriggerService);
        inOrder.verify(alertTriggerService).recordChannelSent(event, feishuSent);
        inOrder.verify(alertTriggerService).recordChannelSent(event, wecomSent);
        inOrder.verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_redeliversClaimedEventWithStableSessionId() {
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1)
        ));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        ArgumentCaptor<NotificationEvent> notificationCaptor = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(notificationDispatcher).dispatchDetailed(notificationCaptor.capture(), isNull(), eq(Set.of()), any());
        assertThat(notificationCaptor.getValue().sessionId()).isEqualTo("alert-99");
        assertThat(notificationCaptor.getValue().sessionStatus()).isEqualTo("ALERT");
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
        verify(alertEventService, never()).rescheduleDeliveryRetry(any(), any(), eq(true));
    }

    @Test
    void retryPendingDeliveries_onlyRetriesChannelsWhoseLatestAttemptFailed() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of(), "wecom"));
        NotificationDeliveryResult wecomSent = NotificationDeliveryResult.sent("wecom", 1);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(wecomSent));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        verifyDispatchedTo(Set.of("wecom"), Set.of());
        verify(alertTriggerService).recordChannelSent(event, wecomSent);
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_skipsChannelsAlreadySentAfterRestart() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of("feishu"), "wecom"));
        NotificationDeliveryResult wecomSent = NotificationDeliveryResult.sent("wecom", 2);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(wecomSent));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        // 首发时 feishu 的成功已逐条落库：重启后只补发 wecom，并把 feishu 作为已成功渠道交给分发器跳过。
        verifyDispatchedTo(Set.of("wecom"), Set.of("feishu"));
        verify(alertTriggerService).recordChannelSent(event, wecomSent);
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_keepsCompensatingWhenRetriedChannelFailsAgain() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of("feishu"), "wecom"));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.failed("wecom", 3, "timeout")
        ));
        givenDispatchReturns(report);
        when(alertEventService.rescheduleDeliveryRetry(event, NOW.plusMinutes(1), true)).thenReturn(true);

        service.retryPendingDeliveries();

        verifyDispatchedTo(Set.of("wecom"), Set.of("feishu"));
        verify(alertTriggerService, never()).recordChannelSent(any(), any());
        verify(alertTriggerService).recordDeliveryResult(event, report, false);
        verify(alertEventService).rescheduleDeliveryRetry(event, NOW.plusMinutes(1), true);
    }

    @Test
    void retryPendingDeliveries_fallsBackToAllChannelsExceptSentWhenOnlyDispatcherFailed() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of("feishu"), "dispatcher"));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("wecom", 1)
        ));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        // feishu 成功后分发器整体异常：没有具体失败渠道，回退全渠道但排除已成功的 feishu。
        verifyDispatchedTo(null, Set.of("feishu"));
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_onlyRetriesFailedChannelWhenMixedWithVirtualDispatcher() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of(), "dispatcher", "wecom"));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("wecom", 2)
        ));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        verifyDispatchedTo(Set.of("wecom"), Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_onlyRetriesAllFailedChannelsWhenMixedWithVirtualDispatcher() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of(), "dispatcher", "feishu", "wecom"));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 2),
                NotificationDeliveryResult.sent("wecom", 2)
        ));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        verifyDispatchedTo(Set.of("feishu", "wecom"), Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_fallsBackToAllChannelsWhenOnlyDispatcherFailed() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of(), "dispatcher"));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1)
        ));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        verify(alertDeliveryLogService).loadChannelDeliveryState(event.getId());
        verifyDispatchedTo(null, Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_fallsBackToAllChannelsWhenNoFailedChannelLogged() {
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1)
        ));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        verify(alertDeliveryLogService).loadChannelDeliveryState(event.getId());
        verifyDispatchedTo(null, Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_recoversDeliveredWhenEveryChannelAlreadySent() {
        // 全部成功后、最终事件更新前崩溃：重启后没有任何渠道需要发送，也不补造成功日志。
        AlertEventEntity event = claimedDueRetry(0, history(Set.of("feishu", "wecom")));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of());
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        verifyDispatchedTo(null, Set.of("feishu", "wecom"));
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
        verify(alertTriggerService, never()).recordChannelSent(any(), any());
        verify(alertEventService, never()).rescheduleDeliveryRetry(any(), any(), anyBoolean());
    }

    @Test
    void retryPendingDeliveries_doesNotResendChannelThatSucceededBeforeLaterFailure() {
        AlertEventEntity event = claimedDueRetry(0, history(Set.of("feishu", "wecom"), "wecom"));
        NotificationDispatchReport report = new NotificationDispatchReport(List.of());
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        // wecom 最新一条是失败，但它成功过一次：有真实失败时只针对这些渠道，排除已成功后为空集，
        // 不回退全渠道去广播其他渠道。
        verifyDispatchedTo(Set.of(), Set.of("feishu", "wecom"));
        verify(alertTriggerService).recordDeliveryResult(event, report, true);
    }

    @Test
    void retryPendingDeliveries_reschedulesFailureWithBoundedBackoff() {
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.failed("feishu", 3, "timeout")
        ));
        givenDispatchReturns(report);
        when(alertEventService.rescheduleDeliveryRetry(event, NOW.plusMinutes(1), true))
                .thenReturn(true);

        service.retryPendingDeliveries();

        verifyDispatchedTo(null, Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, false);
        verify(alertEventService).rescheduleDeliveryRetry(event, NOW.plusMinutes(1), true);
    }

    @Test
    void retryPendingDeliveries_exhaustsEventAfterMaximumAttempts() {
        AlertEventEntity event = claimedDueRetry(2, ChannelDeliveryState.EMPTY);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.failed("feishu", 3, "timeout")
        ));
        givenDispatchReturns(report);
        when(alertEventService.rescheduleDeliveryRetry(event, null, false)).thenReturn(true);

        service.retryPendingDeliveries();

        verifyDispatchedTo(null, Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, false);
        verify(alertEventService).rescheduleDeliveryRetry(event, null, false);
    }

    @Test
    void retryPendingDeliveries_skipsEventWhenAnotherInstanceOwnsLease() {
        AlertEventEntity event = retryableEvent(0);
        when(alertEventService.listDueDeliveryRetries(
                NOW, NOW.minusMinutes(1), 3, 50)).thenReturn(List.of(event));
        when(alertEventService.claimDeliveryRetry(eq(event), any(LocalDateTime.class), eq(3)))
                .thenReturn(false);

        service.retryPendingDeliveries();

        verifyNoInteractions(notificationDispatcher, alertTriggerService, alertDeliveryLogService);
    }

    @Test
    void retryPendingDeliveries_stopsWithoutQueryWhenRecoveryIsDisabled() {
        properties.getAlertRecovery().setEnabled(false);

        service.retryPendingDeliveries();

        verifyNoInteractions(alertEventService, alertTriggerService, notificationDispatcher);
    }

    @Test
    void retryPendingDeliveries_convertsDispatcherExceptionIntoPersistentFailure() {
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        doThrow(new IllegalStateException("notification config unavailable"))
                .when(notificationDispatcher)
                .dispatchDetailed(any(NotificationEvent.class), isNull(), eq(Set.of()), any());
        when(alertEventService.rescheduleDeliveryRetry(event, NOW.plusMinutes(1), true))
                .thenReturn(true);

        service.retryPendingDeliveries();

        ArgumentCaptor<NotificationDispatchReport> reportCaptor =
                ArgumentCaptor.forClass(NotificationDispatchReport.class);
        verify(alertTriggerService).recordDeliveryResult(eq(event), reportCaptor.capture(), eq(false));
        assertThat(reportCaptor.getValue().deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channelId()).isEqualTo("dispatcher");
            assertThat(delivery.status()).isEqualTo("FAILED");
            assertThat(delivery.attempts()).isZero();
        });
        verify(alertEventService).rescheduleDeliveryRetry(event, NOW.plusMinutes(1), true);
    }

    @Test
    void retryPendingDeliveries_doesNotRetrySkippedDelivery() {
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.skipped("dispatcher", "no_config_or_disabled")
        ));
        givenDispatchReturns(report);

        service.retryPendingDeliveries();

        verifyDispatchedTo(null, Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, false);
        verify(alertEventService, never()).rescheduleDeliveryRetry(any(), any(), anyBoolean());
    }

    @Test
    void retryPendingDeliveries_reportsStateConflictWhenRescheduleLosesLeaseSnapshot() {
        SimpleMeterRegistry registry = useMetrics();
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.failed("feishu", 3, "timeout")
        ));
        givenDispatchReturns(report);
        when(alertEventService.rescheduleDeliveryRetry(event, NOW.plusMinutes(1), true))
                .thenReturn(false);

        service.retryPendingDeliveries();

        verifyDispatchedTo(null, Set.of());
        verify(alertTriggerService).recordDeliveryResult(event, report, false);
        assertThat(registry.get("agentinvest.alert.delivery.retry")
                .tag("outcome", "conflict")
                .counter()
                .count()).isEqualTo(1D);
        assertThat(registry.get("agentinvest.alert.delivery.retry")
                .tag("outcome", "failure")
                .counter()
                .count()).isZero();
    }

    @Test
    void retryPendingDeliveries_stopsWhenChannelSuccessRecordConflicts() {
        SimpleMeterRegistry registry = useMetrics();
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        NotificationDeliveryResult feishuSent = NotificationDeliveryResult.sent("feishu", 1);
        NotificationDeliveryResult wecomSent = NotificationDeliveryResult.sent("wecom", 1);
        givenDispatchReturns(new NotificationDispatchReport(List.of(feishuSent, wecomSent)));
        doThrow(new OptimisticLockingFailureException("告警投递已被其他执行者接管"))
                .when(alertTriggerService)
                .recordChannelSent(eq(event), any());

        service.retryPendingDeliveries();

        // 首个成功记录冲突后立即停止：不再为后续成功写记录，不写最终汇总，也不重排补偿。
        verify(alertTriggerService).recordChannelSent(event, feishuSent);
        verify(alertTriggerService, never()).recordChannelSent(event, wecomSent);
        verifyNoResultRecorded();
        assertThat(registry.get("agentinvest.alert.delivery.retry")
                .tag("outcome", "conflict")
                .counter()
                .count()).isEqualTo(1D);
        assertThat(registry.get("agentinvest.alert.delivery.retry")
                .tag("outcome", "failure")
                .counter()
                .count()).isZero();
    }

    @Test
    void retryPendingDeliveries_stopsWhenChannelSuccessRecordCannotBePersisted() {
        SimpleMeterRegistry registry = useMetrics();
        AlertEventEntity event = claimedDueRetry(0, ChannelDeliveryState.EMPTY);
        NotificationDeliveryResult feishuSent = NotificationDeliveryResult.sent("feishu", 1);
        givenDispatchReturns(new NotificationDispatchReport(List.of(feishuSent)));
        doThrow(new DataAccessResourceFailureException("db unavailable"))
                .when(alertTriggerService)
                .recordChannelSent(eq(event), any());

        service.retryPendingDeliveries();

        // 落库异常不能被转译成 dispatcher 失败后继续补偿。
        verify(alertTriggerService).recordChannelSent(event, feishuSent);
        verifyNoResultRecorded();
        assertThat(registry.get("agentinvest.alert.delivery.retry")
                .tag("outcome", "failure")
                .counter()
                .count()).isEqualTo(1D);
        assertThat(registry.get("agentinvest.alert.delivery.retry")
                .tag("outcome", "conflict")
                .counter()
                .count()).isZero();
    }

    @Test
    void deliverPendingEvents_interruptedDuringBroadcast_persistsCurrentEventAndStopsClaimingNext() {
        NotificationProperties userProps = enabledUserProps();
        NotificationConfigPersistenceService configPersistenceService = mock(NotificationConfigPersistenceService.class);
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
        NotificationChannel feishu = mock(NotificationChannel.class);
        NotificationChannel wecom = mock(NotificationChannel.class);
        NotificationChannel dingtalk = mock(NotificationChannel.class);
        when(feishu.getChannelId()).thenReturn("feishu");
        when(feishu.isEnabled(userProps)).thenReturn(true);
        when(feishu.send(any(), eq(userProps))).thenReturn(NotificationResult.ok("feishu"));
        when(wecom.getChannelId()).thenReturn("wecom");
        when(wecom.isEnabled(userProps)).thenReturn(true);
        when(wecom.send(any(), eq(userProps))).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return NotificationResult.fail("wecom", "timeout");
        });
        when(dingtalk.getChannelId()).thenReturn("dingtalk");
        when(dingtalk.isEnabled(userProps)).thenReturn(true);
        AlertDeliveryRetryService realDispatcherService = serviceWithRealDispatcher(
                List.of(feishu, wecom, dingtalk), configPersistenceService);

        AlertEventEntity firstEvent = retryableEvent(0);
        firstEvent.setId(99L);
        firstEvent.setInitialDeliveryPending(true);
        AlertEventEntity secondEvent = retryableEvent(0);
        secondEvent.setId(100L);
        secondEvent.setInitialDeliveryPending(true);
        when(alertEventService.listPendingFirstDeliveries(50)).thenReturn(List.of(firstEvent, secondEvent));
        when(alertEventService.claimDeliveryRetry(eq(firstEvent), any(LocalDateTime.class), eq(3)))
                .thenAnswer(invocation -> {
                    firstEvent.setInitialDeliveryPending(false);
                    firstEvent.setNextDeliveryRetryAt(invocation.getArgument(1));
                    return true;
                });
        when(alertEventService.rescheduleDeliveryRetry(firstEvent, NOW.plusMinutes(1), true)).thenReturn(true);

        try {
            realDispatcherService.deliverPendingEvents();

            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(alertTriggerService).recordChannelSent(firstEvent, NotificationDeliveryResult.sent("feishu", 1));
            ArgumentCaptor<NotificationDispatchReport> reportCaptor =
                    ArgumentCaptor.forClass(NotificationDispatchReport.class);
            verify(alertTriggerService).recordDeliveryResult(eq(firstEvent), reportCaptor.capture(), eq(false));
            assertThat(reportCaptor.getValue().deliveries()).containsExactly(
                    NotificationDeliveryResult.sent("feishu", 1),
                    NotificationDeliveryResult.failed("wecom", 1, "interrupted"),
                    NotificationDeliveryResult.failed("dingtalk", 0, "interrupted_before_send"));
            verify(alertEventService).rescheduleDeliveryRetry(firstEvent, NOW.plusMinutes(1), true);
            verify(alertEventService, never()).claimDeliveryRetry(eq(secondEvent), any(), anyInt());
            verify(wecom, times(1)).send(any(), eq(userProps));
            verify(dingtalk, never()).send(any(), any());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void retryPendingDeliveries_interruptedDuringTargetedRetry_persistsCurrentEventAndStopsClaimingNext() {
        NotificationProperties userProps = enabledUserProps();
        NotificationConfigPersistenceService configPersistenceService = mock(NotificationConfigPersistenceService.class);
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
        NotificationChannel feishu = mock(NotificationChannel.class);
        NotificationChannel wecom = mock(NotificationChannel.class);
        NotificationChannel dingtalk = mock(NotificationChannel.class);
        NotificationChannel sms = mock(NotificationChannel.class);
        when(feishu.getChannelId()).thenReturn("feishu");
        when(wecom.getChannelId()).thenReturn("wecom");
        when(wecom.isEnabled(userProps)).thenReturn(true);
        when(wecom.send(any(), eq(userProps))).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return NotificationResult.fail("wecom", "timeout");
        });
        when(dingtalk.getChannelId()).thenReturn("dingtalk");
        when(dingtalk.isEnabled(userProps)).thenReturn(true);
        when(sms.getChannelId()).thenReturn("sms");
        AlertDeliveryRetryService realDispatcherService = serviceWithRealDispatcher(
                List.of(feishu, wecom, dingtalk, sms), configPersistenceService);

        AlertEventEntity firstEvent = retryableEvent(0);
        firstEvent.setId(99L);
        AlertEventEntity secondEvent = retryableEvent(0);
        secondEvent.setId(100L);
        when(alertEventService.listDueDeliveryRetries(NOW, NOW.minusMinutes(1), 3, 50))
                .thenReturn(List.of(firstEvent, secondEvent));
        when(alertEventService.claimDeliveryRetry(eq(firstEvent), any(LocalDateTime.class), eq(3)))
                .thenAnswer(invocation -> {
                    firstEvent.setDeliveryRetryCount(1);
                    firstEvent.setNextDeliveryRetryAt(invocation.getArgument(1));
                    return true;
                });
        when(alertDeliveryLogService.loadChannelDeliveryState(99L))
                .thenReturn(history(Set.of("feishu"), "wecom", "dingtalk", "missing"));
        when(alertEventService.rescheduleDeliveryRetry(firstEvent, NOW.plusMinutes(1), true)).thenReturn(true);

        try {
            realDispatcherService.retryPendingDeliveries();

            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(alertTriggerService, never()).recordChannelSent(any(), any());
            ArgumentCaptor<NotificationDispatchReport> reportCaptor =
                    ArgumentCaptor.forClass(NotificationDispatchReport.class);
            verify(alertTriggerService).recordDeliveryResult(eq(firstEvent), reportCaptor.capture(), eq(false));
            assertThat(reportCaptor.getValue().deliveries()).containsExactly(
                    NotificationDeliveryResult.failed("wecom", 1, "interrupted"),
                    NotificationDeliveryResult.failed("dingtalk", 0, "interrupted_before_send"),
                    NotificationDeliveryResult.skipped("missing", "channel_unavailable"));
            verify(alertEventService).rescheduleDeliveryRetry(firstEvent, NOW.plusMinutes(1), true);
            verify(alertEventService, never()).claimDeliveryRetry(eq(secondEvent), any(), anyInt());
            verify(feishu, never()).isEnabled(any());
            verify(feishu, never()).send(any(), any());
            verify(sms, never()).isEnabled(any());
            verify(sms, never()).send(any(), any());
            verify(wecom, times(1)).send(any(), eq(userProps));
            verify(dingtalk, never()).send(any(), any());
        } finally {
            Thread.interrupted();
        }
    }

    private NotificationProperties enabledUserProps() {
        NotificationProperties userProps = new NotificationProperties();
        userProps.setEnabled(true);
        return userProps;
    }

    private AlertDeliveryRetryService serviceWithRealDispatcher(
            List<NotificationChannel> channels,
            NotificationConfigPersistenceService configPersistenceService) {
        properties.getRetry().setMaxAttempts(3);
        properties.getRetry().setBackoffDelay(0);
        properties.getRetry().setBackoffMultiplier(1.0);
        NotificationDispatcher realDispatcher = new NotificationDispatcher(
                channels, properties, configPersistenceService);
        return new AlertDeliveryRetryService(
                alertEventService,
                alertTriggerService,
                realDispatcher,
                alertDeliveryLogService,
                properties,
                Clock.fixed(NOW_INSTANT, MARKET_ZONE),
                meterRegistryProvider
        );
    }

    /** 等待首投的事件：成功抢占后 deliveryRetryCount 仍为 0。 */
    private AlertEventEntity firstDeliveryEvent() {
        AlertEventEntity event = retryableEvent(0);
        event.setInitialDeliveryPending(true);
        when(alertEventService.listPendingFirstDeliveries(50)).thenReturn(List.of(event));
        when(alertEventService.claimDeliveryRetry(eq(event), any(), eq(3))).thenReturn(true);
        return event;
    }

    /** 已到期并成功抢占 lease 的重试事件：投递时 deliveryRetryCount=retryCount+1，因此会读取渠道投递历史。 */
    private AlertEventEntity claimedDueRetry(int retryCount, ChannelDeliveryState history) {
        AlertEventEntity event = retryableEvent(retryCount);
        when(alertEventService.listDueDeliveryRetries(
                NOW, NOW.minusMinutes(1), 3, 50)).thenReturn(List.of(event));
        when(alertEventService.claimDeliveryRetry(eq(event), any(LocalDateTime.class), eq(3)))
                .thenAnswer(invocation -> {
                    event.setDeliveryRetryCount(retryCount + 1);
                    event.setNextDeliveryRetryAt(invocation.getArgument(1));
                    return true;
                });
        when(alertDeliveryLogService.loadChannelDeliveryState(event.getId())).thenReturn(history);
        return event;
    }

    private static ChannelDeliveryState history(Set<String> sentChannelIds, String... latestFailedChannelIds) {
        return new ChannelDeliveryState(sentChannelIds, Set.of(latestFailedChannelIds));
    }

    /** 模拟真实分发器：按报告顺序对每个 SENT 结果同步回调，回调抛出时立即中止。 */
    private void givenDispatchReturns(NotificationDispatchReport report) {
        when(notificationDispatcher.dispatchDetailed(any(NotificationEvent.class), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<NotificationDeliveryResult> onSent = invocation.getArgument(3);
                    report.deliveries().stream().filter(NotificationDeliveryResult::success).forEach(onSent);
                    return report;
                });
    }

    /** 只允许一次目标精确的四参投递：不得再走一参或二参的全渠道重载。 */
    private void verifyDispatchedTo(Set<String> targetChannelIds, Set<String> sentChannelIds) {
        if (targetChannelIds == null) {
            verify(notificationDispatcher).dispatchDetailed(
                    any(NotificationEvent.class), isNull(), eq(sentChannelIds), any());
        } else {
            verify(notificationDispatcher).dispatchDetailed(
                    any(NotificationEvent.class), eq(targetChannelIds), eq(sentChannelIds), any());
        }
        verifyNoMoreInteractions(notificationDispatcher);
    }

    private void verifyNoResultRecorded() {
        verify(alertTriggerService, never()).recordDeliveryResult(any(AlertEventEntity.class), any());
        verify(alertTriggerService, never()).recordDeliveryResult(any(AlertEventEntity.class), any(), anyBoolean());
        verify(alertEventService, never()).rescheduleDeliveryRetry(any(), any(), anyBoolean());
    }

    private SimpleMeterRegistry useMetrics() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        when(meterRegistryProvider.getIfAvailable()).thenReturn(registry);
        service.registerMetrics();
        return registry;
    }

    private AlertEventEntity retryableEvent(int retryCount) {
        AlertEventEntity event = new AlertEventEntity();
        event.setId(99L);
        event.setRuleId(7L);
        event.setUserId(1L);
        event.setStockCode("sh600519");
        event.setStockName("贵州茅台");
        event.setRuleType(AlertMonitorService.RULE_TYPE_PRICE);
        event.setTitle("价格高于目标");
        event.setMessage("贵州茅台价格达到 101");
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        event.setDeliveryRetryCount(retryCount);
        event.setCreatedAt(NOW.minusMinutes(10));
        return event;
    }
}
