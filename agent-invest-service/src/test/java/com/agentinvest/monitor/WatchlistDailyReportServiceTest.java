package com.agentinvest.monitor;

import com.agentinvest.alert.AlertTriggerService;
import com.agentinvest.monitor.mapper.WatchlistDailyReportMapper;
import com.agentinvest.monitor.mapper.WatchlistDailyReportMapper.LatestView;
import com.agentinvest.notification.NotificationDispatchReport;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.user.UserService;
import com.agentinvest.user.entity.User;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.StockQuote;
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
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WatchlistDailyReportServiceTest {

    private static final Long USER_ID = 1L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Mock
    private UserService userService;

    // 保留真实的涨跌幅和价格格式化，只把自选股、行情读取替换为固定数据。
    @Spy
    private WatchlistMonitorSupport monitorSupport = new WatchlistMonitorSupport(null, null);

    @Mock
    private NotificationDispatcher notificationDispatcher;

    @Mock
    private AlertTriggerService alertTriggerService;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private WatchlistDailyReportMapper dailyReportMapper;

    @Mock
    private ScheduledNotificationPreferenceService preferenceService;

    private WatchlistDailyReportService service;

    @BeforeEach
    void setUp() {
        service = new WatchlistDailyReportService(userService, monitorSupport, notificationDispatcher,
                alertTriggerService, redisTemplate, dailyReportMapper, preferenceService);
    }

    @Test
    @DisplayName("daily report counts every quote, queries views only for board codes and renders verification")
    void dailyReport_statsFromAllQuotes_viewsQueriedOnlyForBoardCodes() {
        // 输入顺序刻意打乱：强弱榜按涨跌幅排序，统计仍覆盖全部 8 只行情。
        givenActiveUser(
                List.of(stock(" sh600001 "), stock("SH600002"), stock("sh600003"), stock("SH600004"),
                        stock("sh600005"), stock("Sh600006"), stock("SH600007"), stock("sh600008 ")),
                List.of(
                        quote("SH600005", "股票E", "-1.00", "22.20"),
                        quote("SH600001", "股票A", "5.00", "101.50"),
                        quote("SH600008", " ", "2.00", "33.30"),
                        quote("SH600006", "股票F", "-3.00", "44.40"),
                        quote("SH600002", "股票B", "3.00", "55.80"),
                        quote("SH600007", "股票G", "-5.00", "9.90"),
                        quote("SH600003", "股票C", "1.00", "7.77"),
                        quote("SH600004", "股票D", "0.00", "6.66")));
        givenLockAcquiredAndDeliveryAllowed();
        // 只查一次，参数是强弱两榜去重后的 6 个代码（强榜在前），均为 trim + 小写结果。
        List<String> queriedCodes = List.of(
                "sh600001", "sh600002", "sh600008", "sh600007", "sh600006", "sh600005");
        when(dailyReportMapper.selectLatestViews(USER_ID, queriedCodes)).thenReturn(List.of(
                view("SH600001", "BULLISH", "WATCH", "VERIFIED", "2.50"),
                view("sh600002", "BEARISH", "AVOID", "FAILED", null),
                view("sh600007", "BEARISH", null, "PENDING", null),
                view("sh600005", "NEUTRAL", " ", null, null)));

        service.sendDailyReports();

        verify(dailyReportMapper).selectLatestViews(USER_ID, queriedCodes);
        NotificationEvent event = sentEvent();
        String reportDate = LocalDate.now(ZONE).toString();
        assertThat(event.summary()).isEqualTo(reportDate + " 自选股收盘日报\n"
                + "覆盖 8 只自选股，成功获取 8 只行情。\n"
                + "上涨 4 只，下跌 3 只，平均涨跌幅 0.25%。\n"
                + "\n表现较强：\n"
                + "- 股票A(SH600001)：5.00%，收盘/现价 101.50，最近观点 看多/WATCH，验证 已验证 2.50%\n"
                + "- 股票B(SH600002)：3.00%，收盘/现价 55.80，最近观点 看空/AVOID，验证 异常\n"
                + "- SH600008(SH600008)：2.00%，收盘/现价 33.30\n"
                + "\n表现较弱：\n"
                + "- 股票G(SH600007)：-5.00%，收盘/现价 9.90，最近观点 看空，验证 待验证\n"
                + "- 股票F(SH600006)：-3.00%，收盘/现价 44.40\n"
                + "- 股票E(SH600005)：-1.00%，收盘/现价 22.20，最近观点 中性\n");
        verify(valueOperations).setIfAbsent(
                "monitor:watchlist:daily-report:" + reportDate + ":1", "1", Duration.ofHours(36));
        verify(alertTriggerService).recordMonitoringEvent(eq(USER_ID), eq("WATCHLIST"), eq("自选股"),
                eq("WATCHLIST_DAILY_REPORT"), eq("自选股收盘日报"), eq(event.summary()), eq("INFO"), any());
    }

    @Test
    @DisplayName("daily report keeps input order for ties on both boards and queries overlapping codes once")
    void dailyReport_tiedChangePercent_keepsInputOrderAndQueriesOverlapOnce() {
        // 四只并列第一：强榜取输入顺序前 3 只，弱榜是 T 在前、并列项仍按输入顺序 P、Q，而不是把强榜反转成 R、Q、P。
        givenActiveUser(
                List.of(stock("sz000001"), stock("sz000002"), stock("sz000003"), stock("sz000004"),
                        stock("sz000005")),
                List.of(
                        quote("sz000001", "P", "1.00", "10.00"),
                        quote("sz000002", "Q", "1.00", "10.00"),
                        quote("sz000003", "R", "1.00", "10.00"),
                        quote("sz000004", "S", "1.00", "10.00"),
                        quote("sz000005", "T", "-2.00", "10.00")));
        givenLockAcquiredAndDeliveryAllowed();
        // P、Q 同时在两榜，查询参数去重后只剩 4 个代码。
        List<String> queriedCodes = List.of("sz000001", "sz000002", "sz000003", "sz000005");
        when(dailyReportMapper.selectLatestViews(USER_ID, queriedCodes)).thenReturn(List.of());

        service.sendDailyReports();

        verify(dailyReportMapper).selectLatestViews(USER_ID, queriedCodes);
        NotificationEvent event = sentEvent();
        assertThat(event.summary())
                .contains("覆盖 5 只自选股，成功获取 5 只行情。\n上涨 4 只，下跌 1 只，平均涨跌幅 0.40%。");
        assertThat(boardLines(event.summary())).containsExactly(
                "- P(sz000001)：1.00%", "- Q(sz000002)：1.00%", "- R(sz000003)：1.00%",
                "- T(sz000005)：-2.00%", "- P(sz000001)：1.00%", "- Q(sz000002)：1.00%");
    }

    @Test
    @DisplayName("daily report without quotes skips the user before querying views, locking and sending")
    void dailyReport_noQuotes_skipsWithoutQueryingViews() {
        givenActiveUser(List.of(stock("sh600519")), List.of());

        service.sendDailyReports();

        verifyNoInteractions(dailyReportMapper, redisTemplate, notificationDispatcher, alertTriggerService);
    }

    @Test
    @DisplayName("daily report sends without querying views when no board code belongs to the watchlist")
    void dailyReport_noBoardCodeInWatchlist_sendsWithoutQueryingViews() {
        givenActiveUser(
                List.of(stock("600519"), stock("000001")),
                List.of(
                        quote("sh600519", "贵州茅台", "1.20", "1700.00"),
                        quote("sz000001", "平安银行", "-0.50", "11.00")));
        givenLockAcquiredAndDeliveryAllowed();

        service.sendDailyReports();

        assertThat(sentEvent().summary())
                .contains("覆盖 2 只自选股，成功获取 2 只行情。\n上涨 1 只，下跌 1 只，平均涨跌幅 0.35%。")
                .doesNotContain("最近观点");
        verifyNoInteractions(dailyReportMapper);
    }

    private void givenActiveUser(List<WatchlistStock> stocks, List<StockQuote> quotes) {
        User user = new User();
        user.setId(USER_ID);
        user.setStatus("ACTIVE");
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(user));
        when(preferenceService.isEnabled(USER_ID, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT)).thenReturn(true);
        doReturn(stocks).when(monitorSupport).loadUserWatchlistStocks(USER_ID);
        doReturn(quotes).when(monitorSupport).fetchQuotes(stocks);
    }

    private void givenLockAcquiredAndDeliveryAllowed() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), eq("1"), eq(Duration.ofHours(36)))).thenReturn(true);
        when(notificationDispatcher.dispatchDetailed(any())).thenReturn(new NotificationDispatchReport(List.of()));
    }

    private NotificationEvent sentEvent() {
        ArgumentCaptor<NotificationEvent> captor = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(notificationDispatcher).dispatchDetailed(captor.capture());
        return captor.getValue();
    }

    private List<String> boardLines(String summary) {
        return Arrays.stream(summary.split("\n"))
                .filter(line -> line.startsWith("- "))
                .map(line -> line.substring(0, line.indexOf("，")))
                .toList();
    }

    private WatchlistStock stock(String code) {
        WatchlistStock stock = new WatchlistStock();
        stock.setStockCode(code);
        return stock;
    }

    private StockQuote quote(String code, String name, String changePercent, String price) {
        return StockQuote.builder()
                .code(code)
                .name(name)
                .changePercent(new BigDecimal(changePercent))
                .price(new BigDecimal(price))
                .build();
    }

    private LatestView view(String stockCode, String stance, String action, String verificationStatus,
            String returnPct) {
        return new LatestView(stockCode, stance, action, verificationStatus,
                returnPct == null ? null : new BigDecimal(returnPct));
    }
}
