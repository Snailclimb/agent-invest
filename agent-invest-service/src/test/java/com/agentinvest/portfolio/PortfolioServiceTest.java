package com.agentinvest.portfolio;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.agentinvest.portfolio.bo.PortfolioItemBO;
import com.agentinvest.portfolio.bo.PortfolioOverviewBO;
import com.agentinvest.portfolio.bo.PortfolioRiskDataBO;
import com.agentinvest.watchlist.WatchlistDomainService;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockQuote;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.support.TaskExecutorAdapter;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("PortfolioService")
class PortfolioServiceTest {

    @Mock
    private WatchlistDomainService watchlistService;
    @Mock
    private MarketDataService marketDataService;

    private PortfolioService portfolioService;
    private ExecutorService riskExecutor;

    @BeforeEach
    void setUp() {
        riskExecutor = Executors.newFixedThreadPool(4);
        portfolioService = newPortfolioService(Duration.ofSeconds(2));
    }

    @AfterEach
    void tearDown() {
        riskExecutor.shutdownNow();
    }

    @Test
    @DisplayName("只统计 costPrice 和 volume 都有效的自选股")
    void filtersInvalidHoldings() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L),
                holding("sz002594", "比亚迪", null, 500L),
                holding("sz300750", "宁德时代", "20.00", null),
                holding("sh601318", "中国平安", "0.00", 100L),
                holding("sz000858", "五粮液", "15.00", 0L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getItems()).hasSize(1);
        assertThat(overview.getItems().getFirst().getStockCode()).isEqualTo("sh600519");
        assertThat(overview.getTotalCost()).isEqualByComparingTo("10000.00");
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("12000.00");
    }

    @Test
    @DisplayName("行情批量接口异常：全部持仓标记不可用，汇总指标为 null，接口不抛异常")
    void quoteBatchFailureDegradesGracefully() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenThrow(new RuntimeException("upstream down"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getItems()).hasSize(1);
        assertThat(overview.getItems().getFirst().isQuoteAvailable()).isFalse();
        assertThat(overview.getTotalCost()).isNull();
        assertThat(overview.getUnavailableCost()).isEqualByComparingTo("10000.00");
        assertThat(overview.getTotalMarketValue()).isNull();
        assertThat(overview.getFloatingProfit()).isNull();
        assertThat(overview.getRiskTradingDays()).isEqualTo(0);
        assertThat(overview.getRiskExcludedStockCodes()).containsExactly("sh600519");
        assertThat(overview.getRiskEligibleHoldingCount()).isEqualTo(1);
        assertThat(overview.getRiskCoveredHoldingCount()).isEqualTo(0);
        assertThat(overview.getRiskCoverageRatio()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("部分行情缺失：缺失票不可用，有行情票正常计算，口径一致")
    void partialQuoteMissing() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L),
                holding("sz002594", "比亚迪", "20.00", 500L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getItems()).hasSize(2);
        assertThat(overview.getItems().get(0).isQuoteAvailable()).isTrue();
        assertThat(overview.getItems().get(1).isQuoteAvailable()).isFalse();
        assertThat(overview.getTotalCost()).isEqualByComparingTo("10000.00");
        assertThat(overview.getUnavailableCost()).isEqualByComparingTo("10000.00");
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("12000.00");
    }

    @Test
    @DisplayName("行情代码大小写差异时仍能匹配")
    void matchesQuoteCodeCaseInsensitively() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("SH600519", "12.00", "11.00")));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getItems().getFirst().isQuoteAvailable()).isTrue();
        assertThat(overview.getItems().getFirst().getMarketValue()).isEqualByComparingTo("12000.00");
    }

    @Test
    @DisplayName("无有效持仓时返回空总览")
    void emptyHoldings() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sz002594", "比亚迪", null, null)));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getItems()).isEmpty();
        assertThat(overview.getTotalCost()).isNull();
        assertThat(overview.getUnavailableCost()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("单只股票 K 线查询失败：仅剔除该股票，其余持仓正常计算风险指标")
    void singleKLineFailureExcluded() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L),
                holding("sz002594", "比亚迪", "20.00", 500L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00"),
                quote("sz002594", "22.00", "20.00")));
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenThrow(new RuntimeException("kline upstream down"));
        when(marketDataService.getKLineDataResult(eq("sz002594"), eq("day"), anyInt()))
                .thenReturn(freshKLines(25));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getRiskExcludedStockCodes()).containsExactly("sh600519");
        assertThat(overview.getRiskTradingDays()).isEqualTo(25);
        // 比亚迪 K 线价格恒定，风险指标为 0
        assertThat(overview.getAnnualizedVolatility()).isEqualByComparingTo("0.00");
        assertThat(overview.getMaxDrawdown()).isEqualByComparingTo("0.00");
        assertThat(overview.getVar95()).isEqualByComparingTo("0.00");
        assertThat(overview.getRiskLevel()).isEqualTo("HIGH");
        assertThat(overview.getRiskEligibleHoldingCount()).isEqualTo(2);
        assertThat(overview.getRiskCoveredHoldingCount()).isEqualTo(1);
        assertThat(overview.getRiskCoverageRatio()).isEqualByComparingTo("50.00");
        assertThat(overview.getRiskDataComplete()).isFalse();
    }

    @Test
    @DisplayName("全部 K 线查询失败：历史指标为空，HHI 仍可判定高集中度风险")
    void allKLineFailuresDegradeGracefully() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L),
                holding("sz002594", "比亚迪", "20.00", 500L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00"),
                quote("sz002594", "22.00", "20.00")));
        when(marketDataService.getKLineDataResult(anyString(), eq("day"), anyInt()))
                .thenThrow(new RuntimeException("kline upstream down"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getAnnualizedVolatility()).isNull();
        assertThat(overview.getMaxDrawdown()).isNull();
        assertThat(overview.getVar95()).isNull();
        assertThat(overview.getRiskLevel()).isEqualTo("HIGH");
        assertThat(overview.getRiskTradingDays()).isEqualTo(0);
        assertThat(overview.getRiskExcludedStockCodes())
                .containsExactlyInAnyOrder("sh600519", "sz002594");
        // 盈亏部分不受 K 线失败影响
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("23000.00");
    }

    @Test
    @DisplayName("K 线数据不足：历史指标为空，返回实际天数且 HHI 仍可判定风险")
    void insufficientKLineData() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(freshKLines(10));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getAnnualizedVolatility()).isNull();
        assertThat(overview.getMaxDrawdown()).isNull();
        assertThat(overview.getVar95()).isNull();
        assertThat(overview.getRiskLevel()).isEqualTo("HIGH");
        assertThat(overview.getRiskTradingDays()).isEqualTo(10);
        assertThat(overview.getRiskExcludedStockCodes()).isEmpty();
    }

    @Test
    @DisplayName("K 线返回空列表：视为无数据并剔除该股票")
    void emptyKLineExcluded() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.empty("empty"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getRiskExcludedStockCodes()).containsExactly("sh600519");
        assertThat(overview.getAnnualizedVolatility()).isNull();
        assertThat(overview.getRiskTradingDays()).isEqualTo(0);
    }

    @Test
    @DisplayName("多只持仓的 K 线查询并发启动，单票等待不会阻塞后续股票")
    void kLineQueriesStartConcurrently() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L),
                holding("sz002594", "比亚迪", "20.00", 500L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00"),
                quote("sz002594", "22.00", "20.00")));
        CountDownLatch bothStarted = new CountDownLatch(2);
        when(marketDataService.getKLineDataResult(anyString(), eq("day"), anyInt()))
                .thenAnswer(invocation -> {
                    bothStarted.countDown();
                    if (!bothStarted.await(1, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("K 线查询未并发启动");
                    }
                    return freshKLines(25);
                });

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getRiskExcludedStockCodes()).isEmpty();
        assertThat(overview.getRiskTradingDays()).isEqualTo(25);
    }

    @Test
    @DisplayName("风险 K 线超过整体预算：未完成股票被剔除且接口及时返回")
    void kLinePhaseTimeoutExcludesUnfinishedStock() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));
        CountDownLatch neverReleased = new CountDownLatch(1);
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenAnswer(invocation -> {
                    try {
                        neverReleased.await();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                    return KLineQueryResult.empty("empty");
                });
        portfolioService = newPortfolioService(Duration.ofMillis(100));

        long startedAt = System.nanoTime();
        PortfolioOverviewBO overview = portfolioService.getOverview();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        assertThat(elapsed).isLessThan(Duration.ofSeconds(1));
        assertThat(overview.getRiskExcludedStockCodes()).containsExactly("sh600519");
        assertThat(overview.getRiskTradingDays()).isEqualTo(0);
    }

    @Test
    @DisplayName("风险只覆盖少数持仓时不发布低风险等级")
    void partialRiskCoverageDoesNotPublishLowRisk() {
        List<WatchlistStock> holdings = new ArrayList<>();
        List<StockQuote> quotes = new ArrayList<>();
        for (int index = 1; index <= 7; index++) {
            String code = "sh60000" + index;
            holdings.add(holding(code, "股票" + index, "10.00", 100L));
            quotes.add(quote(code, "10.00", "10.00"));
        }
        when(watchlistService.getAllStocks()).thenReturn(holdings);
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(quotes);
        when(marketDataService.getKLineDataResult(anyString(), eq("day"), anyInt()))
                .thenAnswer(invocation -> "sh600001".equals(invocation.getArgument(0))
                        ? freshKLines(25)
                        : KLineQueryResult.empty("empty"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getHhi()).isEqualByComparingTo("1428.57");
        assertThat(overview.getAnnualizedVolatility()).isEqualByComparingTo("0.00");
        assertThat(overview.getRiskExcludedStockCodes()).hasSize(6);
        assertThat(overview.getRiskLevel()).isNull();
        assertThat(overview.getRiskCoveredHoldingCount()).isEqualTo(1);
        assertThat(overview.getRiskEligibleHoldingCount()).isEqualTo(7);
        assertThat(overview.getRiskCoverageRatio()).isEqualByComparingTo("14.29");
        assertThat(overview.getRiskDataComplete()).isFalse();
    }

    @Test
    @DisplayName("风险 K 线读取保留陈旧状态，不再退化为只返回列表的旧接口")
    void riskKLineUsesMetadataAwareQuery() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.stale(klines(25), "redis-stale"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        verify(marketDataService).getKLineDataResult(
                eq("sh600519"), eq("day"), eq(PortfolioRiskCalculator.MAX_TRADING_DAYS));
        assertThat(overview.getRiskStaleStockCodes()).containsExactly("sh600519");
        assertThat(overview.getRiskDataDetails()).hasSize(1);
        assertThat(overview.getRiskDataDetails().getFirst().fetchedAt()).isNull();
        assertThat(overview.getRiskDataDetails().getFirst().reason()).isEqualTo("UNKNOWN");
        assertThat(overview.getRiskAsOf()).isEqualTo(LocalDate.of(2026, 1, 29));
        assertThat(overview.getRiskDataComplete()).isFalse();
        assertThat(overview.getRiskLevel()).isEqualTo("HIGH");
    }

    @Test
    @DisplayName("逐票质量保留真实采集时间、失败原因和未参与计算的持仓")
    void riskDetailsCoverFreshStaleAndUnavailableHoldings() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 100L),
                holding("sz300750", "宁德时代", "10.00", 100L),
                holding("sz002594", "比亚迪", "10.00", 100L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00"), quote("sz300750", "12.00", "11.00"),
                quote("sz002594", "12.00", "11.00")));
        var fetched = java.time.Instant.parse("2026-10-29T07:05:00Z");
        var retryAt = java.time.Instant.parse("2026-10-30T07:05:00Z");
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(klines(25), "Sina", fetched, "redis"));
        when(marketDataService.getKLineDataResult(eq("sz300750"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.stale(klines(25), "Tencent", fetched, "rate_limited")
                        .withFailureDetails("local_rate_limit", retryAt));
        when(marketDataService.getKLineDataResult(eq("sz002594"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.empty("timeout"));

        var overview = portfolioService.getOverview();
        assertThat(overview.getRiskDataDetails()).hasSize(3);
        var fresh = overview.getRiskDataDetails().get(0);
        var stale = overview.getRiskDataDetails().get(1);
        var unavailable = overview.getRiskDataDetails().get(2);
        assertThat(fresh.status()).isEqualTo("FRESH");
        assertThat(fresh.fetchedAt()).isEqualTo(fetched);
        assertThat(fresh.reason()).isNull();
        assertThat(stale.status()).isEqualTo("STALE");
        assertThat(stale.stockName()).isEqualTo("宁德时代");
        assertThat(stale.source()).isEqualTo("Tencent");
        assertThat(stale.reason()).isEqualTo("LOCAL_RATE_LIMIT");
        assertThat(stale.fetchedAt()).isEqualTo(fetched);
        assertThat(stale.retryAt()).isEqualTo(retryAt);
        assertThat(unavailable.status()).isEqualTo("UNAVAILABLE");
        assertThat(unavailable.reason()).isEqualTo("TIMEOUT");
        assertThat(unavailable.fetchedAt()).isNull();
        assertThat(overview.getRiskCoveredHoldingCount()).isEqualTo(2);
        assertThat(overview.getRiskDataComplete()).isFalse();
        assertThat(overview.getRiskLevelReasons()).containsExactly("HIGH_CONCENTRATION");
    }

    @Test
    @DisplayName("风险阶段超时后会中断仍在执行的 K 线任务")
    void timeoutInterruptsRunningKLineTask() throws InterruptedException {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 1000L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));
        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        AtomicBoolean interruptedFlag = new AtomicBoolean(false);
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenAnswer(invocation -> {
                    taskStarted.countDown();
                    try {
                        new CountDownLatch(1).await();
                    } catch (InterruptedException ex) {
                        interruptedFlag.set(true);
                        interrupted.countDown();
                        Thread.currentThread().interrupt();
                    }
                    return KLineQueryResult.empty("interrupted");
                });
        portfolioService = newPortfolioService(Duration.ofMillis(100));

        var overview = portfolioService.getOverview();
        assertThat(overview.getRiskDataDetails()).hasSize(1);
        assertThat(overview.getRiskDataDetails().getFirst().reason()).isEqualTo("TIMEOUT");
        assertThat(overview.getRiskDataDetails().getFirst().status()).isEqualTo("UNAVAILABLE");

        assertThat(taskStarted.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(interruptedFlag).isTrue();
    }

    @Test
    @DisplayName("风险执行器拒绝后仍提供逐票质量明细并保留实时收益")
    void rejectedRiskTaskKeepsQuoteAndReturnsBusyDetail() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 100L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00")));
        riskExecutor.shutdownNow();
        var overview = portfolioService.getOverview();
        assertThat(overview.getRiskDataDetails()).hasSize(1);
        assertThat(overview.getRiskDataDetails().getFirst().reason()).isEqualTo("BUSY");
        assertThat(overview.getRiskExcludedStockCodes()).containsExactly("sh600519");
        assertThat(overview.getRiskCoveredHoldingCount()).isZero();
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("1200.00");
    }

    @Test
    @DisplayName("同一股票的多笔持仓复用行情和日 K：按规范码各请求一次，逐笔保留原始代码、名称和股数")
    void duplicateHoldingsReuseQuoteAndKLine() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台A", "10.00", 100L),
                holding("sz002594", "比亚迪", "20.00", 500L),
                holding("600519.SH", "贵州茅台B", "12.00", 300L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("SH600519", "12.00", "11.00"),
                quote("sz002594", "22.00", "20.00")));
        when(marketDataService.getKLineDataResult(anyString(), eq("day"), anyInt()))
                .thenAnswer(invocation -> KLineQueryResult.fresh(
                        klines(25, "sh600519".equals(invocation.getArgument(0)) ? "1" : "-2"), "test"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        verify(marketDataService).getRealTimeQuotes(List.of("sh600519", "sz002594"));
        verify(marketDataService, times(1)).getKLineDataResult(eq("sh600519"), eq("day"), anyInt());
        verify(marketDataService, times(2)).getKLineDataResult(anyString(), eq("day"), anyInt());
        assertThat(overview.getItems())
                .extracting(PortfolioItemBO::getStockCode, PortfolioItemBO::getStockName, PortfolioItemBO::getVolume)
                .containsExactly(
                        tuple("sh600519", "贵州茅台A", 100L),
                        tuple("sz002594", "比亚迪", 500L),
                        tuple("600519.SH", "贵州茅台B", 300L));
        assertThat(overview.getItems().get(2).getMarketValue()).isEqualByComparingTo("3600.00");
        assertThat(overview.getRiskDataDetails())
                .extracting(PortfolioRiskDataBO::stockCode, PortfolioRiskDataBO::stockName, PortfolioRiskDataBO::status)
                .containsExactly(
                        tuple("sh600519", "贵州茅台A", "FRESH"),
                        tuple("sz002594", "比亚迪", "FRESH"),
                        tuple("600519.SH", "贵州茅台B", "FRESH"));
        assertThat(overview.getRiskEligibleHoldingCount()).isEqualTo(3);
        assertThat(overview.getRiskCoveredHoldingCount()).isEqualTo(3);
        assertThat(overview.getRiskCoverageRatio()).isEqualByComparingTo("100.00");
        assertThat(overview.getRiskExcludedStockCodes()).isEmpty();

        // 两笔茅台的风险结果应与合并为 400 股的持仓一致
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台A", "10.00", 400L),
                holding("sz002594", "比亚迪", "20.00", 500L)));
        PortfolioOverviewBO merged = portfolioService.getOverview();

        assertThat(merged.getAnnualizedVolatility()).isPositive();
        assertThat(overview.getAnnualizedVolatility()).isEqualByComparingTo(merged.getAnnualizedVolatility());
        assertThat(overview.getMaxDrawdown()).isEqualByComparingTo(merged.getMaxDrawdown());
        assertThat(overview.getVar95()).isEqualByComparingTo(merged.getVar95());
        assertThat(overview.getRiskTradingDays()).isEqualTo(25);
    }

    @Test
    @DisplayName("同一股票的多笔持仓日 K 失败：只请求一次，仍按持仓逐行剔除")
    void duplicateKLineFailureExcludedPerHolding() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台A", "10.00", 100L),
                holding("600519.SH", "贵州茅台B", "12.00", 300L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("SH600519", "12.00", "11.00")));
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenThrow(new RuntimeException("kline upstream down"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        verify(marketDataService).getRealTimeQuotes(List.of("sh600519"));
        verify(marketDataService, times(1)).getKLineDataResult(anyString(), eq("day"), anyInt());
        assertThat(overview.getRiskExcludedStockCodes()).containsExactly("sh600519", "600519.SH");
        assertThat(overview.getRiskDataDetails())
                .extracting(PortfolioRiskDataBO::stockCode, PortfolioRiskDataBO::stockName, PortfolioRiskDataBO::reason)
                .containsExactly(
                        tuple("sh600519", "贵州茅台A", "FETCH_FAILED"),
                        tuple("600519.SH", "贵州茅台B", "FETCH_FAILED"));
        assertThat(overview.getRiskEligibleHoldingCount()).isEqualTo(2);
        assertThat(overview.getRiskCoveredHoldingCount()).isZero();
        assertThat(overview.getRiskCoverageRatio()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("日 K 只有日期没有收盘价时不拉低风险截止日期，该股票仍被排除")
    void dateOnlyKLineDoesNotAffectRiskAsOf() {
        when(watchlistService.getAllStocks()).thenReturn(List.of(
                holding("sh600519", "贵州茅台", "10.00", 100L),
                holding("sz002594", "比亚迪", "20.00", 500L)));
        when(marketDataService.getRealTimeQuotes(anyList())).thenReturn(List.of(
                quote("sh600519", "12.00", "11.00"),
                quote("sz002594", "22.00", "20.00")));
        List<KLineData> dateOnly = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            dateOnly.add(KLineData.builder().date(LocalDate.of(2024, 1, 8).plusDays(i)).build());
        }
        when(marketDataService.getKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(dateOnly, "test"));
        when(marketDataService.getKLineDataResult(eq("sz002594"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(klines(LocalDate.of(2026, 2, 5), 25, "0"), "test"));

        PortfolioOverviewBO overview = portfolioService.getOverview();

        assertThat(overview.getRiskAsOf()).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(overview.getRiskExcludedStockCodes()).containsExactly("sh600519");
        assertThat(overview.getRiskCoveredHoldingCount()).isEqualTo(1);
    }

    private WatchlistStock holding(String code, String name, String costPrice, Long volume) {
        WatchlistStock stock = new WatchlistStock();
        stock.setStockCode(code);
        stock.setStockName(name);
        stock.setCostPrice(costPrice == null ? null : new BigDecimal(costPrice));
        stock.setVolume(volume);
        return stock;
    }

    private StockQuote quote(String code, String price, String preClose) {
        return StockQuote.builder()
                .code(code)
                .price(new BigDecimal(price))
                .preClose(new BigDecimal(preClose))
                .build();
    }

    private List<KLineData> klines(int days) {
        return klines(days, "0");
    }

    private List<KLineData> klines(int days, String step) {
        return klines(LocalDate.of(2026, 1, 5), days, step);
    }

    /** 从 startDate 起 days 根日 K，收盘价从 100 起每根递增 step。 */
    private List<KLineData> klines(LocalDate startDate, int days, String step) {
        List<KLineData> list = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            BigDecimal close = new BigDecimal("100")
                    .add(new BigDecimal(step).multiply(BigDecimal.valueOf(i)));
            list.add(KLineData.builder()
                    .date(startDate.plusDays(i))
                    .close(close)
                    .build());
        }
        return list;
    }

    private KLineQueryResult freshKLines(int days) {
        return KLineQueryResult.fresh(klines(days), "test");
    }

    private PortfolioService newPortfolioService(Duration requestTimeout) {
        PortfolioRiskProperties properties = new PortfolioRiskProperties();
        properties.setRequestTimeout(requestTimeout);
        return new PortfolioService(
                watchlistService,
                marketDataService,
                new TaskExecutorAdapter(riskExecutor),
                properties);
    }
}
