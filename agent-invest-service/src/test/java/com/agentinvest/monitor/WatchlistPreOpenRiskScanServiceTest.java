package com.agentinvest.monitor;

import com.agentinvest.alert.AlertTriggerService;
import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;
import com.agentinvest.common.monitor.RuntimeObservations.Snapshot;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.notification.NotificationDispatchReport;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.user.UserService;
import com.agentinvest.user.entity.User;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.KLineData;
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
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WatchlistPreOpenRiskScanServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    // 固定在交易日 09:05，即主任务的触发时刻
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-18T01:05:00Z"), ZONE);
    private static final Duration LOCK_TTL = Duration.ofHours(18);
    // 09:05 到当日 24:00 再加一小时
    private static final Duration PENDING_TTL = Duration.ofHours(15).plusMinutes(55);
    private static final String TITLE_LINE = " 自选股开盘前风险扫描\n";
    private static final String HIGH_RISK_LINE = "- 股票C(SH600003)：风险分 10，收盘 80.00，日涨跌 -20.00%，5 日 -20.00%，"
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
    private WatchlistPreOpenRiskScanService service;
    private String scanDate;

    @BeforeEach
    void setUp() {
        observations = new RuntimeObservations(new SimpleMeterRegistry(), 15, 20);
        service = new WatchlistPreOpenRiskScanService(userService, monitorSupport, marketDataService,
                notificationDispatcher, alertTriggerService, redisTemplate, preferenceService,
                CLOCK, tradingCalendarCacheService, retryQueue);
        service.setObservations(observations);
        scanDate = LocalDate.now(CLOCK).toString();
    }

    @Test
    @DisplayName("pre-open risk scan isolates failed stocks and still scores the remaining ones")
    void preOpenRiskScan_failedStocks_stillScoresRemainingStocks() {
        givenActiveUsers(user(1L));
        givenWatchlist(1L, List.of(stock("SH600001", "股票A"), stock("SH600002", "股票B"),
                stock("SH600003", "股票C"), stock("SH600004", "股票D")));
        when(marketDataService.getKLineData("SH600001", "day", 80))
                .thenThrow(new IllegalStateException("provider unavailable"));
        // 有效日 K 只有 19 根
        when(marketDataService.getKLineData("SH600002", "day", 80)).thenReturn(klines(19, "100"));
        // 前 19 根收盘 100、最后一根 80：命中高风险
        when(marketDataService.getKLineData("SH600003", "day", 80)).thenReturn(klines(20, "80"));
        // 20 根有效日 K 中夹着空行和日期、收盘价缺失的行：剔除后仍参与分析，只是零分
        when(marketDataService.getKLineData("SH600004", "day", 80)).thenReturn(withInvalidRows(klines(20, "100")));
        givenLockAcquiredAndDeliveryAllowed();

        service.scanPreOpenRisks();

        NotificationEvent event = sentEvent();
        assertThat(event.summary()).isEqualTo(scanDate + TITLE_LINE
                + "自选股共 4 只，已分析 2 只，未分析 2 只。\n"
                + "已分析的股票中，高风险 1 只，中风险 0 只。\n"
                + "\n风险靠前：\n"
                + HIGH_RISK_LINE)
                .doesNotContain("provider unavailable");
        verify(valueOperations).setIfAbsent(lockKey(1L), "1", LOCK_TTL);
        verify(alertTriggerService).recordMonitoringEvent(eq(1L), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_RISK_SCAN"), eq("自选股开盘前风险扫描"), eq(event.summary()), eq("HIGH"), any());
        // 部分成功不入待补集合
        verifyNoInteractions(retryQueue);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk scan with partial data and zero signals limits the wording to analyzed stocks")
    void preOpenRiskScan_partialZeroSignals_wordsLimitedToAnalyzedStocks() {
        givenActiveUsers(user(1L));
        givenWatchlist(1L, List.of(stock("SH600001", "股票A"), stock("SH600002", "股票B"),
                stock("SH600003", "股票C")));
        when(marketDataService.getKLineData("SH600001", "day", 80))
                .thenThrow(new IllegalStateException("provider unavailable"));
        when(marketDataService.getKLineData("SH600002", "day", 80)).thenReturn(null);
        when(marketDataService.getKLineData("SH600003", "day", 80)).thenReturn(klines(20, "100"));
        givenLockAcquiredAndDeliveryAllowed();

        service.scanPreOpenRisks();

        NotificationEvent event = sentEvent();
        assertThat(event.summary()).isEqualTo(scanDate + TITLE_LINE
                + "自选股共 3 只，已分析 1 只，未分析 2 只。\n"
                + "已分析的股票中，高风险 0 只，中风险 0 只。\n"
                + "\n已分析的股票中暂无明显风险信号。");
        verify(alertTriggerService).recordMonitoringEvent(eq(1L), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_RISK_SCAN"), eq("自选股开盘前风险扫描"), eq(event.summary()), eq("INFO"), any());
        // 部分恢复且零风险同样不入待补集合
        verifyNoInteractions(retryQueue);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk scan skips the user without locking when every stock fails and continues")
    void preOpenRiskScan_allStocksFailed_skipsUserWithoutLockAndContinues() {
        givenActiveUsers(user(1L), user(2L));
        givenWatchlist(1L, List.of(stock("SH600001", "股票A"), stock("SH600002", "股票B")));
        givenWatchlist(2L, List.of(stock("SH600003", "股票C")));
        when(marketDataService.getKLineData("SH600001", "day", 80))
                .thenThrow(new IllegalStateException("provider unavailable"));
        when(marketDataService.getKLineData("SH600002", "day", 80)).thenReturn(List.of());
        when(marketDataService.getKLineData("SH600003", "day", 80)).thenReturn(klines(20, "80"));
        givenLockAcquiredAndDeliveryAllowed();

        service.scanPreOpenRisks();

        // 只发出用户 2 的通知：用户 1 全股失败后不拿锁、不通知、不记事件，只登记到当日待补集合。
        NotificationEvent event = sentEvent();
        assertThat(event.userId()).isEqualTo(2L);
        assertThat(event.summary()).isEqualTo(scanDate + TITLE_LINE
                + "覆盖 1 只自选股，识别高风险 1 只，中风险 0 只。\n"
                + "\n风险靠前：\n"
                + HIGH_RISK_LINE);
        verify(valueOperations).setIfAbsent(lockKey(2L), "1", LOCK_TTL);
        verify(valueOperations, never()).setIfAbsent(eq(lockKey(1L)), anyString(), any(Duration.class));
        verify(alertTriggerService).recordMonitoringEvent(eq(2L), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_RISK_SCAN"), eq("自选股开盘前风险扫描"), eq(event.summary()), eq("HIGH"), any());
        verify(alertTriggerService, never()).recordMonitoringEvent(
                eq(1L), any(), any(), any(), any(), any(), any(), any());
        verify(retryQueue).enqueue("1", LocalDate.parse(scanDate), PENDING_TTL);
        verifyNoMoreInteractions(retryQueue);
        assertObservation(Outcome.PARTIAL);
    }

    @Test
    @DisplayName("pre-open risk scan does not resend when the daily lock is rejected")
    void preOpenRiskScan_lockRejected_doesNotResend() {
        givenActiveUsers(user(1L));
        givenWatchlist(1L, List.of(stock("SH600001", "股票A")));
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "80"));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), eq("1"), eq(LOCK_TTL))).thenReturn(false);

        service.scanPreOpenRisks();

        verify(valueOperations).setIfAbsent(lockKey(1L), "1", LOCK_TTL);
        verifyNoInteractions(notificationDispatcher, alertTriggerService);
        assertObservation(Outcome.SUCCESS);
    }

    @Test
    @DisplayName("pre-open risk scan with complete data keeps the report text")
    void preOpenRiskScan_completeData_keepsReportText() {
        givenActiveUsers(user(1L), user(2L));
        givenWatchlist(1L, List.of(stock("SH600001", "股票A"), stock("SH600002", "股票B")));
        givenWatchlist(2L, List.of(stock("SH600003", "股票C")));
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenReturn(klines(20, "100"));
        when(marketDataService.getKLineData("SH600002", "day", 80)).thenReturn(klines(20, "100"));
        when(marketDataService.getKLineData("SH600003", "day", 80)).thenReturn(klines(20, "80"));
        givenLockAcquiredAndDeliveryAllowed();

        service.scanPreOpenRisks();

        // 用户 1 零信号，用户 2 有高风险：两份报告都不带未分析计数行，文本与隔离改动前一致。
        ArgumentCaptor<NotificationEvent> captor = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(notificationDispatcher, times(2)).dispatchDetailed(captor.capture());
        List<NotificationEvent> events = captor.getAllValues();
        assertThat(events.get(0).summary()).isEqualTo(scanDate + TITLE_LINE
                + "覆盖 2 只自选股，识别高风险 0 只，中风险 0 只。\n"
                + "\n暂无明显风险信号，可按原计划观察盘中走势。");
        assertThat(events.get(1).summary()).isEqualTo(scanDate + TITLE_LINE
                + "覆盖 1 只自选股，识别高风险 1 只，中风险 0 只。\n"
                + "\n风险靠前：\n"
                + HIGH_RISK_LINE);
        verify(alertTriggerService).recordMonitoringEvent(eq(1L), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_RISK_SCAN"), eq("自选股开盘前风险扫描"), eq(events.get(0).summary()), eq("INFO"), any());
        verify(alertTriggerService).recordMonitoringEvent(eq(2L), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_RISK_SCAN"), eq("自选股开盘前风险扫描"), eq(events.get(1).summary()), eq("HIGH"), any());
        // 数据齐全（含零风险）不入待补集合
        verifyNoInteractions(retryQueue);
        assertObservation(Outcome.SUCCESS);
    }

    @Test
    @DisplayName("pre-open risk scan does not swallow errors raised by a single stock")
    void preOpenRiskScan_stockError_propagates() {
        givenActiveUsers(user(1L));
        givenWatchlist(1L, List.of(stock("SH600001", "股票A"), stock("SH600002", "股票B")));
        when(marketDataService.getKLineData("SH600001", "day", 80)).thenThrow(new AssertionError("boom"));

        assertThatThrownBy(service::scanPreOpenRisks).isInstanceOf(AssertionError.class);

        verify(marketDataService, never()).getKLineData("SH600002", "day", 80);
        verifyNoInteractions(redisTemplate, notificationDispatcher, alertTriggerService);
        assertObservation(Outcome.FAILED);
    }

    private void givenActiveUsers(User... users) {
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(users));
    }

    private void givenWatchlist(Long userId, List<WatchlistStock> stocks) {
        when(preferenceService.isEnabled(userId, ScheduledNotificationTask.WATCHLIST_RISK_SCAN)).thenReturn(true);
        doReturn(stocks).when(monitorSupport).loadUserWatchlistStocks(userId);
    }

    private void givenLockAcquiredAndDeliveryAllowed() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), eq("1"), eq(LOCK_TTL))).thenReturn(true);
        when(notificationDispatcher.dispatchDetailed(any())).thenReturn(new NotificationDispatchReport(List.of()));
    }

    private NotificationEvent sentEvent() {
        ArgumentCaptor<NotificationEvent> captor = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(notificationDispatcher).dispatchDetailed(captor.capture());
        return captor.getValue();
    }

    /** 本轮只记录一个 PREOPEN 结果，且就是期望的结果。 */
    private void assertObservation(Outcome expected) {
        Snapshot preopen = observations.snapshot().stream()
                .filter(snapshot -> snapshot.id().equals("PREOPEN"))
                .findFirst()
                .orElseThrow();
        assertThat(preopen.counts().get(expected)).isEqualTo(1L);
        assertThat(preopen.counts().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(1L);
    }

    private String lockKey(Long userId) {
        return "monitor:watchlist:pre-open-risk:" + scanDate + ":" + userId;
    }

    private User user(Long userId) {
        User user = new User();
        user.setId(userId);
        user.setStatus("ACTIVE");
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
            rows.add(kline(start.plusDays(i), i == count - 1 ? lastClose : "100"));
        }
        return rows;
    }

    /** 在有效日 K 中间夹入空行、收盘价缺失和日期缺失的行。 */
    private List<KLineData> withInvalidRows(List<KLineData> valid) {
        List<KLineData> rows = new ArrayList<>(valid.subList(0, 10));
        rows.add(null);
        rows.add(kline(valid.get(0).getDate(), null));
        rows.add(kline(null, "100"));
        rows.addAll(valid.subList(10, valid.size()));
        return rows;
    }

    private KLineData kline(LocalDate date, String close) {
        return KLineData.builder()
                .date(date)
                .close(close == null ? null : new BigDecimal(close))
                .build();
    }
}
