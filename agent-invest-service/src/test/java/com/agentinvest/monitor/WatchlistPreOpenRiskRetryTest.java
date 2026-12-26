package com.agentinvest.monitor;

import com.agentinvest.alert.AlertTriggerService;
import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Snapshot;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.market.calendar.TradingDayDecision;
import com.agentinvest.notification.NotificationDispatchReport;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.user.UserService;
import com.agentinvest.user.entity.User;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.TradingDayStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WatchlistPreOpenRiskRetryTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDate SCAN_DATE = LocalDate.of(2026, 12, 18);
    private static final Duration LOCK_TTL = Duration.ofHours(18);
    private static final String HIGH_RISK_LINE = "- 股票A(SH600001)：风险分 10，收盘 80.00，日涨跌 -20.00%，5 日 -20.00%，"
            + "20 日回撤 -20.00%\n"
            + "  触发：前一交易日大跌 -20.00%；5 日累计走弱 -20.00%；距 20 日高点回撤 -20.00%；收盘价低于 20 日均线\n";

    @Mock
    private UserService userService;

    // 保留真实的涨跌幅和价格格式化，只把自选股读取替换为固定数据。
    @Spy
    private WatchlistMonitorSupport monitorSupport = new WatchlistMonitorSupport(null, null);

    @Mock
    private MarketDataService marketDataService;

    @Mock
    private NotificationDispatcher notificationDispatcher;

    @Mock
    private AlertTriggerService alertTriggerService;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private ScheduledNotificationPreferenceService preferenceService;

    @Mock
    private TradingCalendarCacheService tradingCalendarCacheService;

    @Mock
    private WatchlistPreOpenRiskRetryQueue retryQueue;

    private RuntimeObservations observations;

    @BeforeEach
    void setUp() {
        observations = new RuntimeObservations(new SimpleMeterRegistry(), 15, 20);
    }

    @Test
    @DisplayName("pre-open risk retry sends once data recovers and removes the user from the pending set")
    void retry_dataRecovered_sendsAndRemovesPending() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "80"));
        givenLockAcquiredAndDeliveryAllowed();

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        NotificationEvent event = sentEvent();
        assertThat(event.userId()).isEqualTo(1L);
        assertThat(event.completedAt()).isEqualTo(SCAN_DATE.atTime(9, 10));
        assertThat(event.summary()).isEqualTo(SCAN_DATE + " 自选股开盘前风险扫描\n"
                + "覆盖 1 只自选股，识别高风险 1 只，中风险 0 只。\n"
                + "\n风险靠前：\n"
                + HIGH_RISK_LINE);
        verify(valueOperations).setIfAbsent(lockKey(1L), "1", LOCK_TTL);
        verify(alertTriggerService).recordMonitoringEvent(eq(1L), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_RISK_SCAN"), eq("自选股开盘前风险扫描"), eq(event.summary()), eq("HIGH"), any());
        verify(retryQueue).remove("1", SCAN_DATE);
        // 只处理待补用户，不重新拉全表
        verify(userService, never()).list(any(LambdaQueryWrapper.class));
        assertObservation(Outcome.SUCCESS);
    }

    @Test
    @DisplayName("pre-open risk retry sends once when only part of the stocks recover and records PARTIAL")
    void retry_partiallyRecovered_sendsOnceAndRecordsPartial() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A"), stock("SH600002", "股票B")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "80"));
        when(marketDataService.getKLineData("SH600002", "day", 80))
                .thenThrow(new IllegalStateException("provider unavailable"));
        givenLockAcquiredAndDeliveryAllowed();

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        // 只恢复一只：照常发一次并移出待补集合，但本轮观测是 PARTIAL 而不是 SUCCESS
        NotificationEvent event = sentEvent();
        assertThat(event.summary()).isEqualTo(SCAN_DATE + " 自选股开盘前风险扫描\n"
                + "自选股共 2 只，已分析 1 只，未分析 1 只。\n"
                + "已分析的股票中，高风险 1 只，中风险 0 只。\n"
                + "\n风险靠前：\n"
                + HIGH_RISK_LINE);
        verify(valueOperations).setIfAbsent(lockKey(1L), "1", LOCK_TTL);
        verify(alertTriggerService).recordMonitoringEvent(eq(1L), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_RISK_SCAN"), eq("自选股开盘前风险扫描"), eq(event.summary()), eq("HIGH"), any());
        verify(retryQueue).remove("1", SCAN_DATE);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk retry keeps a still failing user for round two and then stops")
    void retry_stillFailing_keptForSecondRoundThenRemoved() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        // 第二个时段首次占用成功，同一时段再来一次（其他节点或重复触发）就占不到
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 2)).thenReturn(true, false);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80))
                .thenThrow(new IllegalStateException("provider unavailable"));

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();
        // 第一轮依然全失败：留给第二轮
        verify(retryQueue, never()).remove(any(), any());
        assertObservation(Outcome.PARTIAL);

        serviceAt(LocalTime.of(9, 20)).retryPreOpenRisks();
        serviceAt(LocalTime.of(9, 20)).retryPreOpenRisks();
        // 第二轮是最后一轮：无论结果都移除；同一时段不会再次尝试
        verify(retryQueue).remove("1", SCAN_DATE);
        verify(marketDataService, times(2)).getKLineData("SH600001", "day", 80);
        verifyNoInteractions(notificationDispatcher, alertTriggerService);
        assertObservation(Outcome.PARTIAL, 2);
    }

    @Test
    @DisplayName("pre-open risk retry leaves the user to the node holding the attempt slot")
    void retry_slotTakenByAnotherNode_skipsWithoutTouchingUser() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(false);

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        verify(retryQueue, never()).remove(any(), any());
        verifyNoInteractions(userService, redisTemplate, marketDataService, notificationDispatcher, alertTriggerService);
        assertNoObservation();
    }

    @Test
    @DisplayName("pre-open risk retry removes users who turned the task off without sending")
    void retry_preferenceDisabled_removesPendingWithoutSending() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        when(userService.getById(1L)).thenReturn(user(1L, "ACTIVE"));
        givenNotSent(1L);
        when(preferenceService.isEnabled(1L, ScheduledNotificationTask.WATCHLIST_RISK_SCAN)).thenReturn(false);

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        verify(retryQueue).remove("1", SCAN_DATE);
        verifyNoInteractions(marketDataService, notificationDispatcher, alertTriggerService);
        assertObservation(Outcome.SUCCESS);
    }

    @Test
    @DisplayName("pre-open risk retry removes users with nothing left to retry without sending")
    void retry_alreadySentInactiveOrClearedWatchlist_removesPendingWithoutSending() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("2", "3", "4");
        for (String userId : List.of("2", "3", "4")) {
            when(retryQueue.tryAcquireSlot(userId, SCAN_DATE, 1)).thenReturn(true);
        }
        // 用户 2 已被主任务或其他节点发送，用户 3 已停用，用户 4 清空了自选
        when(redisTemplate.hasKey(lockKey(2L))).thenReturn(true);
        when(redisTemplate.hasKey(lockKey(3L))).thenReturn(false);
        when(redisTemplate.hasKey(lockKey(4L))).thenReturn(false);
        when(userService.getById(3L)).thenReturn(user(3L, "DISABLED"));
        when(userService.getById(4L)).thenReturn(user(4L, "ACTIVE"));
        when(preferenceService.isEnabled(4L, ScheduledNotificationTask.WATCHLIST_RISK_SCAN)).thenReturn(true);
        doReturn(List.of()).when(monitorSupport).loadUserWatchlistStocks(4L);

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        verify(retryQueue).remove("2", SCAN_DATE);
        verify(retryQueue).remove("3", SCAN_DATE);
        verify(retryQueue).remove("4", SCAN_DATE);
        // 已发送的用户不再回查数据库
        verify(userService, never()).getById(2L);
        verifyNoInteractions(marketDataService, notificationDispatcher, alertTriggerService);
        assertObservation(Outcome.SUCCESS);
    }

    @Test
    @DisplayName("pre-open risk retry does nothing outside the two windows")
    void retry_outsideWindows_skipsWithoutObservation() {
        serviceAt(LocalTime.of(9, 9, 59)).retryPreOpenRisks();
        serviceAt(LocalTime.of(9, 30)).retryPreOpenRisks();

        verifyNoInteractions(tradingCalendarCacheService, retryQueue, redisTemplate, userService);
        assertNoObservation();
    }

    @Test
    @DisplayName("pre-open risk retry re-checks the 09:30 deadline right before sending")
    void retry_deadlineReachedBeforeSend_doesNotSend() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 2)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        // 进入时段时还是 09:29:59，取完日 K 已经到 09:30
        AdjustableClock clock = new AdjustableClock(LocalTime.of(9, 29, 59));
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenAnswer(invocation -> {
            clock.setTo(LocalTime.of(9, 30));
            return klines(20, "80");
        });

        serviceWith(clock).retryPreOpenRisks();

        // 到点未发：不申请发送锁、不通知，最后一轮移出待补
        verify(redisTemplate, never()).opsForValue();
        verifyNoInteractions(notificationDispatcher, alertTriggerService);
        verify(retryQueue).remove("1", SCAN_DATE);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk retry skips sending when acquiring the send lock crosses 09:30")
    void retry_deadlineReachedWhileAcquiringLock_doesNotSendAndRemovesPending() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 2)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "80"));
        AdjustableClock clock = new AdjustableClock(LocalTime.of(9, 29, 59));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(lockKey(1L), "1", LOCK_TTL)).thenAnswer(invocation -> {
            clock.setTo(LocalTime.of(9, 30));
            return true;
        });

        serviceWith(clock).retryPreOpenRisks();

        verify(valueOperations).setIfAbsent(lockKey(1L), "1", LOCK_TTL);
        verify(redisTemplate, never()).delete(anyString());
        verifyNoInteractions(notificationDispatcher, alertTriggerService);
        verify(retryQueue).remove("1", SCAN_DATE);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk retry skips sending when acquiring the send lock crosses midnight")
    void retry_dateCrossedWhileAcquiringLock_doesNotSendAndRemovesPending() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "80"));
        AdjustableClock clock = new AdjustableClock(LocalTime.of(9, 10));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(lockKey(1L), "1", LOCK_TTL)).thenAnswer(invocation -> {
            // 次日 09:10 早于次日 09:30，用于验证同日校验而非仅比对时刻。
            clock.setTo(SCAN_DATE.plusDays(1), LocalTime.of(9, 10));
            return true;
        });

        serviceWith(clock).retryPreOpenRisks();

        verify(valueOperations).setIfAbsent(lockKey(1L), "1", LOCK_TTL);
        verify(redisTemplate, never()).delete(anyString());
        verifyNoInteractions(notificationDispatcher, alertTriggerService);
        verify(retryQueue).remove("1", SCAN_DATE);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk retry stops before the next user once 09:30 has passed")
    void retry_deadlineReachedBetweenUsers_stopsRemainingUsers() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1", "2");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 2)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "80"));
        givenLockAcquired();
        // 用户 1 发送时已到 09:30：用户 2 不再占用名额、不再处理
        AdjustableClock clock = new AdjustableClock(LocalTime.of(9, 29));
        when(notificationDispatcher.dispatchDetailed(any())).thenAnswer(invocation -> {
            clock.setTo(LocalTime.of(9, 30));
            return new NotificationDispatchReport(List.of());
        });

        serviceWith(clock).retryPreOpenRisks();

        assertThat(sentEvent().userId()).isEqualTo(1L);
        verify(retryQueue, never()).tryAcquireSlot(eq("2"), any(), anyInt());
        verify(userService, never()).getById(2L);
        verify(retryQueue, never()).remove("2", SCAN_DATE);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk retry only runs on trading days confirmed by the calendar")
    void retry_unknownOrClosedTradingDay_skipsWithoutObservation() {
        when(tradingCalendarCacheService.resolveLocal(SCAN_DATE))
                .thenReturn(decision(TradingDayStatus.UNKNOWN), decision(TradingDayStatus.CLOSED));

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();
        serviceAt(LocalTime.of(9, 20)).retryPreOpenRisks();

        verifyNoInteractions(retryQueue, redisTemplate, userService, notificationDispatcher, alertTriggerService);
        assertNoObservation();
    }

    @Test
    @DisplayName("pre-open risk retry without pending users leaves the PREOPEN observation untouched")
    void retry_noPendingUsers_leavesObservationUntouched() {
        // 主任务已经留下一次 PARTIAL
        observations.start(Signal.PREOPEN).finish(Outcome.PARTIAL);
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending();

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        assertObservation(Outcome.PARTIAL);
        verifyNoInteractions(redisTemplate, userService, notificationDispatcher, alertTriggerService);
    }

    @Test
    @DisplayName("pre-open risk retry isolates user failures and keeps the failed user for round two")
    void retry_userFailure_isolatedAndKeptForSecondRound() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1", "2");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        when(retryQueue.tryAcquireSlot("2", SCAN_DATE, 1)).thenReturn(true);
        givenNotSent(1L, 2L);
        // 用户 1 的自选读取失败，异常只影响自己
        when(userService.getById(1L)).thenReturn(user(1L, "ACTIVE"));
        when(preferenceService.isEnabled(1L, ScheduledNotificationTask.WATCHLIST_RISK_SCAN)).thenReturn(true);
        doThrow(new IllegalStateException("db down")).when(monitorSupport).loadUserWatchlistStocks(1L);
        givenRetryableUser(2L, List.of(stock("SH600002", "股票B")));
        when(marketDataService.getKLineData("SH600002", "day", 80)).thenReturn(klines(20, "100"));
        givenLockAcquiredAndDeliveryAllowed();

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        assertThat(sentEvent().userId()).isEqualTo(2L);
        verify(retryQueue).remove("2", SCAN_DATE);
        verify(retryQueue, never()).remove("1", SCAN_DATE);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk retry never sends when the send lock cannot be acquired from Redis")
    void retry_redisFailure_neverSendsWithoutLock() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "80"));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), eq("1"), eq(LOCK_TTL)))
                .thenThrow(new IllegalStateException("redis down"));

        serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks();

        verifyNoInteractions(notificationDispatcher, alertTriggerService);
        verify(retryQueue, never()).remove("1", SCAN_DATE);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk retry does not swallow errors raised while retrying a user")
    void retry_error_propagates() {
        givenTradingDay(TradingDayStatus.OPEN);
        givenPending("1");
        when(retryQueue.tryAcquireSlot("1", SCAN_DATE, 1)).thenReturn(true);
        givenRetryableUser(1L, List.of(stock("SH600001", "股票A")));
        givenNotSent(1L);
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenThrow(new AssertionError("boom"));

        assertThatThrownBy(() -> serviceAt(LocalTime.of(9, 10)).retryPreOpenRisks())
                .isInstanceOf(AssertionError.class);

        verify(retryQueue, never()).remove(any(), any());
        verifyNoInteractions(notificationDispatcher, alertTriggerService);
        assertObservation(Outcome.FAILED);
    }

    private void givenTradingDay(TradingDayStatus status) {
        when(tradingCalendarCacheService.resolveLocal(SCAN_DATE)).thenReturn(decision(status));
    }

    private void givenPending(String... userIds) {
        when(retryQueue.pendingUserIds(SCAN_DATE)).thenReturn(new LinkedHashSet<>(List.of(userIds)));
    }

    /** 用户仍是 ACTIVE、偏好开启、自选为给定列表。 */
    private void givenRetryableUser(Long userId, List<WatchlistStock> stocks) {
        when(userService.getById(userId)).thenReturn(user(userId, "ACTIVE"));
        when(preferenceService.isEnabled(userId, ScheduledNotificationTask.WATCHLIST_RISK_SCAN)).thenReturn(true);
        doReturn(stocks).when(monitorSupport).loadUserWatchlistStocks(userId);
    }

    /** 当日发送锁尚不存在。 */
    private void givenNotSent(Long... userIds) {
        for (Long userId : userIds) {
            when(redisTemplate.hasKey(lockKey(userId))).thenReturn(false);
        }
    }

    private void givenLockAcquired() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), eq("1"), eq(LOCK_TTL))).thenReturn(true);
    }

    private void givenLockAcquiredAndDeliveryAllowed() {
        givenLockAcquired();
        when(notificationDispatcher.dispatchDetailed(any())).thenReturn(new NotificationDispatchReport(List.of()));
    }

    private NotificationEvent sentEvent() {
        ArgumentCaptor<NotificationEvent> captor = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(notificationDispatcher).dispatchDetailed(captor.capture());
        return captor.getValue();
    }

    /** PREOPEN 只记录 expected，共 expectedTimes 次。 */
    private void assertObservation(Outcome expected, long expectedTimes) {
        Snapshot preopen = preopenSnapshot();
        assertThat(preopen.counts().get(expected)).isEqualTo(expectedTimes);
        assertThat(preopen.counts().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(expectedTimes);
    }

    private void assertObservation(Outcome expected) {
        assertObservation(expected, 1);
    }

    private void assertNoObservation() {
        assertThat(preopenSnapshot().counts().values()).containsOnly(0L);
    }

    private Snapshot preopenSnapshot() {
        return observations.snapshot().stream()
                .filter(snapshot -> snapshot.id().equals("PREOPEN"))
                .findFirst()
                .orElseThrow();
    }

    private Clock fixedClock(LocalTime time) {
        return Clock.fixed(SCAN_DATE.atTime(time).atZone(ZONE).toInstant(), ZONE);
    }

    /** 可拨动的时钟，用来模拟补跑过程中跨过 09:30 或跨日。 */
    private static final class AdjustableClock extends Clock {
        private Instant instant;

        private AdjustableClock(LocalTime time) {
            setTo(time);
        }

        private void setTo(LocalTime time) {
            setTo(SCAN_DATE, time);
        }

        private void setTo(LocalDate date, LocalTime time) {
            instant = date.atTime(time).atZone(ZONE).toInstant();
        }

        @Override
        public ZoneId getZone() {
            return ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    /** 服务运行在扫描日 time 时刻。 */
    private WatchlistPreOpenRiskScanService serviceAt(LocalTime time) {
        return serviceWith(fixedClock(time));
    }

    private WatchlistPreOpenRiskScanService serviceWith(Clock clock) {
        WatchlistPreOpenRiskScanService service = new WatchlistPreOpenRiskScanService(userService, monitorSupport,
                marketDataService, notificationDispatcher, alertTriggerService, redisTemplate, preferenceService,
                clock, tradingCalendarCacheService, retryQueue);
        service.setObservations(observations);
        return service;
    }

    private TradingDayDecision decision(TradingDayStatus status) {
        return new TradingDayDecision(status, "test", null);
    }

    private String lockKey(Long userId) {
        return "monitor:watchlist:pre-open-risk:" + SCAN_DATE + ":" + userId;
    }

    private User user(Long userId, String status) {
        User user = new User();
        user.setId(userId);
        user.setStatus(status);
        return user;
    }

    private WatchlistStock stock(String code, String name) {
        WatchlistStock stock = new WatchlistStock();
        stock.setStockCode(code);
        stock.setStockName(name);
        return stock;
    }

    /** 前 count-1 根收盘 100、最后一根收盘 lastClose；不设涨跌幅和成交量。 */
    private List<KLineData> klines(int count, String lastClose) {
        LocalDate start = LocalDate.of(2026, 11, 2);
        List<KLineData> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(KLineData.builder()
                    .date(start.plusDays(i))
                    .close(new BigDecimal(i == count - 1 ? lastClose : "100"))
                    .build());
        }
        return rows;
    }
}
