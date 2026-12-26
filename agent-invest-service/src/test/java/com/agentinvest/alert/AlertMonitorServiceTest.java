package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.TechnicalIndicatorResult;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.market.calendar.TradingDayDecision;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockQuote;
import com.stock.crawler.model.TechnicalIndicators;
import com.stock.crawler.model.TradingDayStatus;
import com.stock.crawler.model.VolumeUnit;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AlertMonitorService")
class AlertMonitorServiceTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"200,false", "201,false", "401,false", "200,true", "201,true", "401,true"})
    void scansEveryStockWithinQuoteBatchLimit(int stockCount, boolean technical) {
        List<AlertRuleEntity> rules = IntStream.range(0, stockCount).mapToObj(i -> {
            AlertRuleEntity rule = technical
                    ? technicalRule(AlertMonitorService.CONDITION_BOLL_BREAK_UPPER)
                    : priceRule((long) i, AlertMonitorService.CONDITION_ABOVE, "100");
            rule.setStockCode("sh" + (600000 + i));
            return rule;
        }).toList();
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(rules);
        when(marketDataService.getRealTimeQuotes(any())).thenAnswer(invocation -> {
            List<String> codes = invocation.getArgument(0);
            assertThat(codes).hasSizeLessThanOrEqualTo(200);
            return codes.stream().map(code -> StockQuote.builder()
                    .code(code).price(new BigDecimal("101")).build()).toList();
        });
        if (technical) {
            TechnicalIndicators indicators = new TechnicalIndicators();
            indicators.setAdjustment(com.stock.crawler.model.PriceAdjustment.UNADJUSTED);
            indicators.setBollUpper(new BigDecimal("100"));
            when(marketDataService.getTechnicalIndicatorResult(anyString(), org.mockito.ArgumentMatchers.eq(60)))
                    .thenReturn(fresh(indicators));
            service.checkTechnicalAlerts();
        } else {
            service.checkPriceAlerts();
        }
        verify(alertTriggerService, times(stockCount)).createTriggeredEvent(
                any(), any(), anyString(), anyString(), anyString());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(com.stock.crawler.model.PriceAdjustment.class)
    void bollUsesQuotedPriceOnlyWithComparableAdjustment(com.stock.crawler.model.PriceAdjustment adjustment) {
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(
                technicalRule(AlertMonitorService.CONDITION_BOLL_BREAK_UPPER)));
        TechnicalIndicators indicators = new TechnicalIndicators();
        indicators.setAdjustment(adjustment);
        indicators.setBollUpper(new BigDecimal("100"));
        when(marketDataService.getTechnicalIndicatorResult("sh600519", 60)).thenReturn(fresh(indicators));
        when(marketDataService.getRealTimeQuotes(any())).thenReturn(List.of(
                StockQuote.builder().code("sh600519").price(new BigDecimal("101")).build()));
        service.checkTechnicalAlerts();
        boolean comparable = adjustment == com.stock.crawler.model.PriceAdjustment.UNADJUSTED
                || adjustment == com.stock.crawler.model.PriceAdjustment.INDEX;
        verify(alertTriggerService, times(comparable ? 1 : 0)).createTriggeredEvent(
                any(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void failedQuoteBatchDoesNotDiscardSuccessfulBatches() {
        List<AlertRuleEntity> rules = IntStream.range(0, 201).mapToObj(i -> {
            AlertRuleEntity rule = priceRule((long) i, AlertMonitorService.CONDITION_ABOVE, "100");
            rule.setStockCode("sh" + (600000 + i));
            return rule;
        }).toList();
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(rules);
        when(marketDataService.getRealTimeQuotes(any())).thenAnswer(invocation -> {
            List<String> codes = invocation.getArgument(0);
            if (codes.size() == 200) throw new IllegalStateException("provider unavailable");
            return List.of(StockQuote.builder().code(codes.getFirst()).price(new BigDecimal("101")).build());
        });
        service.checkPriceAlerts();
        verify(alertTriggerService).createTriggeredEvent(
                org.mockito.ArgumentMatchers.eq(rules.getLast()), any(), anyString(), anyString(), anyString());
    }

    @Test
    void legacyStockCodeAliasesShareOneQuoteAndStillTrigger() {
        AlertRuleEntity bare = priceRule(1L, AlertMonitorService.CONDITION_ABOVE, "100");
        bare.setStockCode("600519");
        AlertRuleEntity suffix = priceRule(2L, AlertMonitorService.CONDITION_ABOVE, "100");
        suffix.setStockCode("600519.sh");
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(bare, suffix));
        when(marketDataService.getRealTimeQuotes(List.of("sh600519"))).thenReturn(List.of(
                StockQuote.builder().code("sh600519").price(new BigDecimal("101")).build()));
        service.checkPriceAlerts();
        verify(alertTriggerService, times(2)).createTriggeredEvent(any(), any(), anyString(), anyString(), anyString());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(VolumeUnit.class)
    void volumeRatioUsesSharesAndRejectsUnknownUnits(VolumeUnit unit) {
        AlertRuleEntity rule = priceRule(1L, AlertMonitorService.CONDITION_VOLUME_SURGE, "2");
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(rule));
        when(marketDataService.getRealTimeQuotes(List.of("sh600519"))).thenReturn(List.of(
                StockQuote.builder().code("sh600519").price(BigDecimal.TEN).volume(25000L).build()));
        KLineData row = kline(LocalDate.of(2025, 5, 6), unit == VolumeUnit.LOT ? 100 : 10000);
        row.setVolumeUnit(unit);
        when(marketDataService.getKLineData("sh600519", "day", 10)).thenReturn(List.of(row));
        service.checkPriceAlerts();
        if (unit == VolumeUnit.UNKNOWN) {
            verifyNoInteractions(alertTriggerService);
        } else {
            ArgumentCaptor<BigDecimal> value = ArgumentCaptor.forClass(BigDecimal.class);
            verify(alertTriggerService).createTriggeredEvent(any(), value.capture(), anyString(), anyString(), anyString());
            assertThat(value.getValue()).isEqualByComparingTo("2.5");
        }
    }

    @Test
    void volumeRatioNormalizesMixedUnitsAndExcludesToday() {
        AlertRuleEntity rule = priceRule(1L, AlertMonitorService.CONDITION_VOLUME_SURGE, "2");
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(rule));
        when(marketDataService.getRealTimeQuotes(List.of("sh600519"))).thenReturn(List.of(
                StockQuote.builder().code("sh600519").price(BigDecimal.TEN).volume(25000L).build()));
        KLineData lots = kline(LocalDate.of(2025, 5, 6), 100);
        lots.setVolumeUnit(VolumeUnit.LOT);
        KLineData shares = kline(LocalDate.of(2025, 5, 5), 10000);
        KLineData today = kline(LocalDate.of(2025, 5, 7), 999999);
        today.setVolumeUnit(VolumeUnit.UNKNOWN);
        when(marketDataService.getKLineData("sh600519", "day", 10))
                .thenReturn(List.of(today, lots, shares));
        service.checkPriceAlerts();
        ArgumentCaptor<BigDecimal> value = ArgumentCaptor.forClass(BigDecimal.class);
        verify(alertTriggerService).createTriggeredEvent(any(), value.capture(), anyString(), anyString(), anyString());
        assertThat(value.getValue()).isEqualByComparingTo("2.5");
    }

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Instant MARKET_OPEN_INSTANT = LocalDateTime.of(2025, 5, 7, 10, 0)
            .atZone(MARKET_ZONE)
            .toInstant();

    @Mock
    private MarketDataService marketDataService;
    @Mock
    private AlertRuleService alertRuleService;
    @Mock
    private AlertTriggerService alertTriggerService;
    @Mock
    private AlertBaselineStore baselines;
    @Mock
    private TradingCalendarCacheService tradingCalendarCacheService;

    private AlertMonitorService service;

    @BeforeEach
    void setUp() {
        lenient().when(tradingCalendarCacheService.resolveLocal(any(LocalDate.class)))
                .thenAnswer(invocation -> {
                    LocalDate date = invocation.getArgument(0);
                    TradingDayStatus status = date.getDayOfWeek().getValue() >= 6
                            ? TradingDayStatus.CLOSED
                            : TradingDayStatus.OPEN;
                    return new TradingDayDecision(status, "test", Instant.EPOCH);
                });
        lenient().when(baselines.price(anyString(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(new AlertBaselineStore.Sample<>(true, null));
        var last = new java.util.concurrent.atomic.AtomicReference<IndicatorSnapshot>();
        lenient().when(baselines.indicators(anyString(), org.mockito.ArgumentMatchers.anyLong(), any(),
                org.mockito.ArgumentMatchers.anyLong(), any())).thenAnswer(call ->
                new AlertBaselineStore.Sample<>(true, last.getAndSet(call.getArgument(4))));
        service = serviceAt(MARKET_OPEN_INSTANT);
    }

    @Nested
    @DisplayName("isMarketOpenAt(LocalDateTime)")
    class IsMarketOpenAtTests {

        @Test
        @DisplayName("工作日 09:30 为开盘")
        void weekday_0930_isOpen() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 9, 30); // Wednesday
            assertThat(service.isMarketOpenAt(time)).isTrue();
        }

        @Test
        @DisplayName("工作日 11:31 为休市")
        void weekday_1131_isClosed() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 11, 31); // Wednesday
            assertThat(service.isMarketOpenAt(time)).isFalse();
        }

        @Test
        @DisplayName("工作日 13:00 为开盘")
        void weekday_1300_isOpen() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 13, 0); // Wednesday
            assertThat(service.isMarketOpenAt(time)).isTrue();
        }

        @Test
        @DisplayName("周末为休市")
        void weekend_isClosed() {
            // Saturday
            LocalDateTime satMorning = LocalDateTime.of(2025, 5, 10, 10, 0);
            assertThat(service.isMarketOpenAt(satMorning)).isFalse();

            // Sunday
            LocalDateTime sunAfternoon = LocalDateTime.of(2025, 5, 11, 14, 0);
            assertThat(service.isMarketOpenAt(sunAfternoon)).isFalse();
        }

        @Test
        @DisplayName("交易日历标记休市时不扫描")
        void calendarClosedDay_isClosed() {
            LocalDate date = LocalDate.of(2025, 5, 7);
            when(tradingCalendarCacheService.resolveLocal(date))
                    .thenReturn(new TradingDayDecision(
                            TradingDayStatus.CLOSED, "calendar:szse", Instant.EPOCH));

            assertThat(service.isMarketOpenAt(date.atTime(10, 0))).isFalse();
        }

        @Test
        @DisplayName("交易日历未知时保守停扫")
        void unknownCalendarDay_isClosed() {
            LocalDate date = LocalDate.of(2025, 5, 7);
            when(tradingCalendarCacheService.resolveLocal(date))
                    .thenReturn(new TradingDayDecision(
                            TradingDayStatus.UNKNOWN, "none", null));

            assertThat(service.isMarketOpenAt(date.atTime(10, 0))).isFalse();
        }

        @Test
        @DisplayName("上午开盘前 09:29 为休市")
        void beforeMorningSession_isClosed() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 9, 29);
            assertThat(service.isMarketOpenAt(time)).isFalse();
        }

        @Test
        @DisplayName("上午收盘后 11:31 为休市")
        void afterMorningSession_isClosed() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 11, 31);
            assertThat(service.isMarketOpenAt(time)).isFalse();
        }

        @Test
        @DisplayName("上午 session 最后一刻 11:30 仍为开盘")
        void morningSessionLastMinute_isOpen() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 11, 30);
            assertThat(service.isMarketOpenAt(time)).isTrue();
        }

        @Test
        @DisplayName("下午开盘前 12:59 为休市")
        void beforeAfternoonSession_isClosed() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 12, 59);
            assertThat(service.isMarketOpenAt(time)).isFalse();
        }

        @Test
        @DisplayName("下午收盘后 15:01 为休市")
        void afterAfternoonSession_isClosed() {
            LocalDateTime time = LocalDateTime.of(2025, 5, 7, 15, 1);
            assertThat(service.isMarketOpenAt(time)).isFalse();
        }

        @Test
        @DisplayName("边界值：上午 session 的起止时刻")
        void morningSessionBoundaries() {
            LocalDateTime open = LocalDateTime.of(2025, 5, 7, 9, 30);
            LocalDateTime close = LocalDateTime.of(2025, 5, 7, 11, 30);
            assertThat(service.isMarketOpenAt(open)).isTrue();
            assertThat(service.isMarketOpenAt(close)).isTrue();
        }

        @Test
        @DisplayName("边界值：下午 session 的起止时刻")
        void afternoonSessionBoundaries() {
            LocalDateTime open = LocalDateTime.of(2025, 5, 7, 13, 0);
            LocalDateTime close = LocalDateTime.of(2025, 5, 7, 15, 0);
            assertThat(service.isMarketOpenAt(open)).isTrue();
            assertThat(service.isMarketOpenAt(close)).isTrue();
        }
    }

    @Test
    @DisplayName("看空交叉条件使用 HIGH 严重级别")
    void bearishCrossConditions_useHighSeverity() {
        List<String> bearishConditions = List.of(
                AlertMonitorService.CONDITION_MACD_DEATH_CROSS,
                AlertMonitorService.CONDITION_MA5_CROSS_MA10_DOWN,
                AlertMonitorService.CONDITION_KDJ_DEATH_CROSS
        );

        assertThat(bearishConditions)
                .allSatisfy(condition -> assertThat(AlertMonitorService.resolveSeverity(rule(condition)))
                        .isEqualTo("HIGH"));
        assertThat(AlertMonitorService.resolveSeverity(
                rule(AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS)))
                .isEqualTo("MEDIUM");
    }

    @Test
    @DisplayName("价格扫描按股票聚合并只计算一次成交量倍率")
    void checkPriceAlerts_groupsRulesAndCalculatesVolumeRatioOncePerStock() {
        AlertRuleEntity above = priceRule(1L, AlertMonitorService.CONDITION_ABOVE, "100");
        AlertRuleEntity volumeTwo = priceRule(2L, AlertMonitorService.CONDITION_VOLUME_SURGE, "2");
        AlertRuleEntity volumeThree = priceRule(3L, AlertMonitorService.CONDITION_VOLUME_SURGE, "3");
        when(alertRuleService.list(any(LambdaQueryWrapper.class)))
                .thenReturn(List.of(above, volumeTwo, volumeThree));
        StockQuote quote = stockQuote("101", "1.2", 250L);
        when(quote.getCode()).thenReturn("sh600519");
        when(marketDataService.getRealTimeQuotes(List.of("sh600519"))).thenReturn(List.of(quote));
        when(marketDataService.getKLineData("sh600519", "day", 10)).thenReturn(previousKlines());
        when(alertTriggerService.createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());

        service.checkPriceAlerts();

        verify(marketDataService).getRealTimeQuotes(List.of("sh600519"));
        verify(marketDataService).getKLineData("sh600519", "day", 10);
        verify(alertTriggerService, times(2)).createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("价格扫描一次批量获取全部去重股票行情")
    void checkPriceAlerts_fetchesQuotesInOneBatch() {
        AlertRuleEntity first = priceRule(1L, AlertMonitorService.CONDITION_ABOVE, "100");
        AlertRuleEntity second = priceRule(2L, AlertMonitorService.CONDITION_ABOVE, "10");
        second.setStockCode("sz000001");
        second.setStockName("平安银行");
        StockQuote firstQuote = stockQuote("101", "1.2", null);
        StockQuote secondQuote = stockQuote("11", "0.8", null);
        when(firstQuote.getCode()).thenReturn("sh600519");
        when(secondQuote.getCode()).thenReturn("sz000001");
        when(alertRuleService.list(any(LambdaQueryWrapper.class)))
                .thenReturn(List.of(first, second));
        when(marketDataService.getRealTimeQuotes(List.of("sh600519", "sz000001")))
                .thenReturn(List.of(firstQuote, secondQuote));
        when(alertTriggerService.createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());

        service.checkPriceAlerts();

        verify(marketDataService).getRealTimeQuotes(List.of("sh600519", "sz000001"));
        verify(marketDataService, never()).getQuote(anyString());
        verify(alertTriggerService, times(2)).createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("价格扫描不使用旧行情触发预警")
    void checkPriceAlerts_skipsStaleQuotes() {
        AlertRuleEntity rule = priceRule(1L, AlertMonitorService.CONDITION_ABOVE, "100");
        StockQuote quote = org.mockito.Mockito.mock(StockQuote.class);
        when(quote.getCode()).thenReturn("sh600519");
        when(quote.isStale()).thenReturn(true);
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(rule));
        when(marketDataService.getRealTimeQuotes(List.of("sh600519"))).thenReturn(List.of(quote));

        service.checkPriceAlerts();

        verify(alertTriggerService, never()).createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("单条规则触发异常不会阻断同股票的后续规则")
    void checkPriceAlerts_ruleFailureDoesNotSkipSiblingRules() {
        AlertRuleEntity first = priceRule(1L, AlertMonitorService.CONDITION_ABOVE, "100");
        AlertRuleEntity second = priceRule(2L, AlertMonitorService.CONDITION_ABOVE, "100");
        StockQuote quote = stockQuote("101", "1.2", null);
        when(quote.getCode()).thenReturn("sh600519");
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(first, second));
        when(marketDataService.getRealTimeQuotes(List.of("sh600519"))).thenReturn(List.of(quote));
        when(alertTriggerService.createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalArgumentException("invalid rule snapshot"))
                .thenReturn(Optional.empty());

        service.checkPriceAlerts();

        verify(alertTriggerService, times(2)).createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("技术指标扫描用连续快照识别 MACD 金叉")
    void checkTechnicalAlerts_detectsCrossAcrossConsecutiveSnapshots() {
        AlertRuleEntity rule = technicalRule(AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS);
        when(alertRuleService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(rule));
        TechnicalIndicators previous = indicators("0", "1");
        TechnicalIndicators current = indicators("2", "1");
        when(marketDataService.getTechnicalIndicatorResult("sh600519", 60))
                .thenReturn(fresh(previous), fresh(current));
        StockQuote quote = StockQuote.builder().code("sh600519").price(new BigDecimal("101")).build();
        when(marketDataService.getRealTimeQuotes(List.of("sh600519"))).thenReturn(List.of(quote));
        when(alertTriggerService.createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());

        service.checkTechnicalAlerts();
        service.checkTechnicalAlerts();

        verify(marketDataService, never()).getQuote(anyString());
        verify(alertTriggerService).createTriggeredEvent(
                any(AlertRuleEntity.class), any(BigDecimal.class), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("休市时不加载规则或行情")
    void scheduledChecks_skipAllWorkWhenMarketIsClosed() {
        AlertMonitorService closedService = serviceAt(LocalDateTime.of(2025, 5, 10, 10, 0)
                .atZone(MARKET_ZONE)
                .toInstant());

        closedService.checkPriceAlerts();
        closedService.checkTechnicalAlerts();

        verifyNoInteractions(marketDataService, alertRuleService, alertTriggerService, baselines);
    }

    private AlertRuleEntity rule(String conditionType) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setConditionType(conditionType);
        return rule;
    }

    private AlertRuleEntity priceRule(Long id, String conditionType, String target) {
        AlertRuleEntity rule = activeRule(id, AlertMonitorService.RULE_TYPE_PRICE, conditionType);
        rule.setTargetValue(new BigDecimal(target));
        return rule;
    }

    private AlertRuleEntity technicalRule(String conditionType) {
        return activeRule(7L, AlertMonitorService.RULE_TYPE_TECHNICAL, conditionType);
    }

    private AlertRuleEntity activeRule(Long id, String ruleType, String conditionType) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setId(id);
        rule.setUserId(1L);
        rule.setStockCode("sh600519");
        rule.setStockName("贵州茅台");
        rule.setRuleType(ruleType);
        rule.setConditionType(conditionType);
        rule.setEnabled(true);
        rule.setTriggered(false);
        rule.setRepeatable(false);
        return rule;
    }

    private StockQuote stockQuote(String price, String changePercent, Long volume) {
        StockQuote quote = org.mockito.Mockito.mock(StockQuote.class);
        when(quote.getPrice()).thenReturn(price == null ? null : new BigDecimal(price));
        if (changePercent != null) {
            when(quote.getChangePercent()).thenReturn(new BigDecimal(changePercent));
        }
        if (volume != null) {
            when(quote.getVolume()).thenReturn(volume);
        }
        return quote;
    }

    private TechnicalIndicators indicators(String dif, String dea) {
        TechnicalIndicators indicators = new TechnicalIndicators();
        indicators.setMacdDif(new BigDecimal(dif));
        indicators.setMacdDea(new BigDecimal(dea));
        return indicators;
    }

    private List<KLineData> previousKlines() {
        return List.of(
                kline(LocalDate.of(2025, 4, 30), 100L),
                kline(LocalDate.of(2025, 5, 1), 100L),
                kline(LocalDate.of(2025, 5, 2), 100L),
                kline(LocalDate.of(2025, 5, 5), 100L),
                kline(LocalDate.of(2025, 5, 6), 100L)
        );
    }

    private KLineData kline(LocalDate date, long volume) {
        KLineData kline = new KLineData();
        kline.setDate(date);
        kline.setVolume(volume);
        kline.setVolumeUnit(VolumeUnit.SHARE);
        return kline;
    }

    private TechnicalIndicatorResult fresh(TechnicalIndicators indicators) {
        return TechnicalIndicatorResult.success(indicators, 60, 60, 35, false, "test", indicators.getDate());
    }

    private AlertMonitorService serviceAt(Instant instant) {
        return new AlertMonitorService(
                marketDataService,
                alertRuleService,
                alertTriggerService,
                baselines,
                Clock.fixed(instant, MARKET_ZONE),
                tradingCalendarCacheService
        );
    }
}
