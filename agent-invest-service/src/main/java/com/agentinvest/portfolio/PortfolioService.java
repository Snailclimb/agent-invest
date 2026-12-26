package com.agentinvest.portfolio;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.portfolio.bo.PortfolioOverviewBO;
import com.agentinvest.portfolio.bo.PortfolioRiskDataBO;
import com.agentinvest.watchlist.WatchlistDomainService;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockQuote;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * 持仓收益看板服务（只读，不涉及交易）。
 *
 * <p>基于自选股的成本价与持仓量，叠加实时行情计算收益总览；
 * 只统计 costPrice 和 volume 都有效的自选股，行情缺失的单票标记为不可用，不影响整页。</p>
 *
 * <p>风险指标基于最近 60 个交易日日 K 计算；单只股票 K 线查询失败或无数据时
 * 仅将该股票从风险计算中剔除并记录，不影响其余持仓和整页返回。</p>
 */
@Slf4j
@Service
public class PortfolioService {

    private static final String KLINE_PERIOD_DAY = "day";

    private final WatchlistDomainService watchlistService;
    private final MarketDataService marketDataService;
    private final AsyncTaskExecutor riskExecutor;
    private final Duration riskRequestTimeout;

    public PortfolioService(
            WatchlistDomainService watchlistService,
            MarketDataService marketDataService,
            @Qualifier("portfolioRiskExecutor") AsyncTaskExecutor riskExecutor,
            PortfolioRiskProperties riskProperties) {
        this.watchlistService = watchlistService;
        this.marketDataService = marketDataService;
        this.riskExecutor = riskExecutor;
        this.riskRequestTimeout = riskProperties.getRequestTimeout();
    }

    /**
     * 汇总当前登录用户的持仓收益总览。
     */
    public PortfolioOverviewBO getOverview() {
        List<WatchlistStock> holdings = watchlistService.getAllStocks().stream()
                .filter(PortfolioService::isValidHolding)
                .toList();
        Map<String, StockQuote> quotesByCode = holdings.isEmpty() ? Map.of() : loadQuotesByCode(holdings);
        List<PortfolioCalculator.HoldingQuoteInput> inputs = holdings.stream()
                .map(stock -> toInput(stock, quotesByCode.get(
                        StockCodeNormalizer.normalizeStockCode(stock.getStockCode()))))
                .toList();
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(inputs);
        enrichWithRiskMetrics(overview, inputs);
        return overview;
    }

    /**
     * 基于日 K 线为总览补充风险指标；单票失败仅剔除，不拖垮整页。
     */
    private void enrichWithRiskMetrics(
            PortfolioOverviewBO overview, List<PortfolioCalculator.HoldingQuoteInput> inputs) {
        overview.setRiskEligibleHoldingCount(inputs.size());
        overview.setRiskStaleStockCodes(List.of());
        overview.setRiskExcludedStockCodes(List.of());
        overview.setRiskDataDetails(List.of());
        overview.setRiskLevelReasons(List.of());
        if (inputs.isEmpty()) {
            overview.setRiskTradingDays(0);
            overview.setRiskCoveredHoldingCount(0);
            overview.setRiskCoverageRatio(null);
            overview.setRiskDataComplete(false);
            return;
        }

        RiskSeriesBatch riskSeriesBatch = loadRiskSeriesConcurrently(inputs);

        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(riskSeriesBatch.series());
        boolean concentrationComplete = overview.getUnavailableHoldingCount() == 0;
        boolean historicalDataComplete = riskSeriesBatch.excludedStockCodes().isEmpty()
                && riskSeriesBatch.staleStockCodes().isEmpty();
        boolean riskDataComplete = concentrationComplete && historicalDataComplete;
        overview.setAnnualizedVolatility(metrics.annualizedVolatility());
        overview.setMaxDrawdown(metrics.maxDrawdown());
        overview.setVar95(metrics.var95());
        overview.setRiskTradingDays(metrics.tradingDays());
        overview.setRiskExcludedStockCodes(riskSeriesBatch.excludedStockCodes());
        overview.setRiskCoveredHoldingCount(riskSeriesBatch.series().size());
        overview.setRiskCoverageRatio(percentage(riskSeriesBatch.series().size(), inputs.size()));
        overview.setRiskStaleStockCodes(riskSeriesBatch.staleStockCodes());
        overview.setRiskAsOf(riskSeriesBatch.asOf());
        overview.setRiskDataDetails(riskSeriesBatch.details());
        overview.setRiskLevelReasons(PortfolioRiskCalculator.highRiskReasons(
                metrics.annualizedVolatility(), overview.getHhi(), concentrationComplete));
        overview.setRiskDataComplete(riskDataComplete);
        overview.setRiskLevel(PortfolioRiskCalculator.resolveRiskLevel(
                metrics.annualizedVolatility(),
                overview.getHhi(),
                concentrationComplete,
                riskDataComplete));
    }

    /**
     * 同一规范代码只提交一次日 K 读取，按首次出现顺序在统一截止时间内收集结果或失败原因。
     */
    private RiskSeriesBatch loadRiskSeriesConcurrently(
            List<PortfolioCalculator.HoldingQuoteInput> inputs) {
        Map<String, SubmittedRiskTask> tasksByCode = new LinkedHashMap<>();
        for (PortfolioCalculator.HoldingQuoteInput input : inputs) {
            String stockCode = StockCodeNormalizer.normalizeStockCode(input.stockCode());
            if (tasksByCode.containsKey(stockCode)) {
                continue;
            }
            try {
                tasksByCode.put(stockCode, new SubmittedRiskTask(
                        stockCode, riskExecutor.submit(() -> loadRiskSeries(stockCode))));
            } catch (TaskRejectedException ex) {
                log.warn("portfolio_risk_kline_rejected stockCode={}", stockCode);
                tasksByCode.put(stockCode, new SubmittedRiskTask(stockCode, null));
            }
        }

        long timeoutNanos = Math.max(1L, riskRequestTimeout.toNanos());
        long deadlineNanos = System.nanoTime() + timeoutNanos;
        Map<String, RiskSeriesLoadResult> resultsByCode = new HashMap<>();
        LocalDate asOf = null;
        boolean timedOut = false;
        boolean interrupted = false;
        for (SubmittedRiskTask task : tasksByCode.values()) {
            String stockCode = task.stockCode();
            if (task.future() == null) {
                resultsByCode.put(stockCode, RiskSeriesLoadResult.unavailable("BUSY"));
                continue;
            }
            try {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (!task.future().isDone() && remainingNanos <= 0) {
                    throw new TimeoutException("portfolio risk deadline exceeded");
                }
                RiskSeriesLoadResult result = task.future().isDone()
                        ? task.future().get()
                        : task.future().get(remainingNanos, TimeUnit.NANOSECONDS);
                resultsByCode.put(stockCode, result);
                if (result.usable() && result.asOf() != null && (asOf == null || result.asOf().isBefore(asOf))) {
                    asOf = result.asOf();
                }
            } catch (TimeoutException ex) {
                timedOut = true;
                cancelUnfinished(tasksByCode.values());
                resultsByCode.put(stockCode, RiskSeriesLoadResult.unavailable("TIMEOUT"));
            } catch (InterruptedException ex) {
                interrupted = true;
                cancelUnfinished(tasksByCode.values());
                resultsByCode.put(stockCode, RiskSeriesLoadResult.unavailable("INTERRUPTED"));
            } catch (ExecutionException | CancellationException ex) {
                resultsByCode.put(stockCode, RiskSeriesLoadResult.unavailable(
                        timedOut ? "TIMEOUT" : interrupted ? "INTERRUPTED" : "FETCH_FAILED"));
            }
        }
        if (timedOut) {
            long cancelledCount = tasksByCode.values().stream()
                    .filter(task -> task.future() != null && task.future().isCancelled())
                    .count();
            log.warn("portfolio_risk_kline_timeout cancelledCount={} timeoutMs={}",
                    cancelledCount, riskRequestTimeout.toMillis());
        }
        if (interrupted) {
            log.warn("portfolio_risk_kline_interrupted");
            Thread.currentThread().interrupt();
        }
        return expandRiskSeries(inputs, resultsByCode, asOf);
    }

    /**
     * 按原始持仓顺序逐笔展开：同一股票的多笔持仓共用收盘序列，
     * 但各自使用本笔的原始代码、名称和股数，失败、陈旧等状态逐笔体现。
     */
    private static RiskSeriesBatch expandRiskSeries(
            List<PortfolioCalculator.HoldingQuoteInput> inputs,
            Map<String, RiskSeriesLoadResult> resultsByCode,
            LocalDate asOf) {
        List<PortfolioRiskCalculator.StockPriceSeries> series = new ArrayList<>(inputs.size());
        List<String> excluded = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        List<PortfolioRiskDataBO> details = new ArrayList<>(inputs.size());
        for (PortfolioCalculator.HoldingQuoteInput input : inputs) {
            RiskSeriesLoadResult result = resultsByCode.get(
                    StockCodeNormalizer.normalizeStockCode(input.stockCode()));
            details.add(toRiskDetail(input.stockCode(), input.stockName(), result));
            if (result.closeByDate() == null) {
                excluded.add(input.stockCode());
                continue;
            }
            series.add(new PortfolioRiskCalculator.StockPriceSeries(
                    input.stockCode(), input.volume(), result.closeByDate()));
            if (result.stale()) {
                stale.add(input.stockCode());
            }
        }
        return new RiskSeriesBatch(
                List.copyOf(series),
                List.copyOf(excluded),
                List.copyOf(stale),
                asOf, List.copyOf(details));
    }

    private static PortfolioRiskDataBO toRiskDetail(
            String stockCode, String stockName, RiskSeriesLoadResult result) {
        if (result.failureReason() != null) {
            return PortfolioRiskDataBO.unavailable(stockCode, stockName, result.failureReason());
        }
        return PortfolioRiskDataBO.from(stockCode, stockName, result.queryResult(), result.usable());
    }

    /** 读取单个规范代码的日 K 收盘序列；逐票明细延后到展开阶段按原始代码和名称构造。 */
    private RiskSeriesLoadResult loadRiskSeries(String stockCode) {
        try {
            KLineQueryResult queryResult = marketDataService.getKLineDataResult(
                    stockCode, KLINE_PERIOD_DAY, PortfolioRiskCalculator.MAX_TRADING_DAYS);
            if (queryResult == null) {
                return RiskSeriesLoadResult.unavailable("UNKNOWN");
            }
            NavigableMap<LocalDate, BigDecimal> closeByDate = queryResult.data().stream()
                    .filter(k -> k != null && k.getDate() != null && k.getClose() != null)
                    .collect(Collectors.toMap(
                            KLineData::getDate,
                            KLineData::getClose,
                            (existing, replacement) -> replacement,
                            TreeMap::new));
            return new RiskSeriesLoadResult(
                    closeByDate.isEmpty() ? null : closeByDate,
                    queryResult.stale(),
                    queryResult.asOf(),
                    queryResult,
                    !closeByDate.isEmpty(),
                    null);
        } catch (RuntimeException ex) {
            log.warn("portfolio_risk_kline_failed stockCode={} message={}",
                    stockCode, ex.getMessage());
            return RiskSeriesLoadResult.unavailable("FETCH_FAILED");
        }
    }

    private static void cancelUnfinished(Collection<SubmittedRiskTask> tasks) {
        tasks.stream()
                .map(SubmittedRiskTask::future)
                .filter(future -> future != null && !future.isDone())
                .forEach(future -> future.cancel(true));
    }

    private static BigDecimal percentage(int numerator, int denominator) {
        if (denominator <= 0) {
            return null;
        }
        return BigDecimal.valueOf(numerator)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static boolean isValidHolding(WatchlistStock stock) {
        return stock != null
                && stock.getCostPrice() != null
                && stock.getCostPrice().compareTo(BigDecimal.ZERO) > 0
                && stock.getVolume() != null
                && stock.getVolume() > 0;
    }

    private static PortfolioCalculator.HoldingQuoteInput toInput(WatchlistStock stock, StockQuote quote) {
        boolean available = quote != null && quote.getPrice() != null;
        return new PortfolioCalculator.HoldingQuoteInput(
                stock.getStockCode(),
                stock.getStockName(),
                stock.getCostPrice(),
                stock.getVolume(),
                available ? quote.getPrice() : null,
                available ? quote.getPreClose() : null,
                available,
                available && quote.isStale());
    }

    /** 行情请求、响应和持仓匹配统一按规范代码对齐，同一股票（含代码别名）只请求一次。 */
    private Map<String, StockQuote> loadQuotesByCode(List<WatchlistStock> holdings) {
        List<String> codes = holdings.stream()
                .map(stock -> StockCodeNormalizer.normalizeStockCode(stock.getStockCode()))
                .distinct()
                .toList();
        Map<String, StockQuote> result = new HashMap<>();
        for (int start = 0; start < codes.size(); start += QuoteService.MAX_CODES_PER_REQUEST) {
            List<String> batch = codes.subList(
                    start, Math.min(start + QuoteService.MAX_CODES_PER_REQUEST, codes.size()));
            try {
                for (StockQuote quote : marketDataService.getRealTimeQuotes(batch)) {
                    if (quote != null && quote.getCode() != null && !quote.getCode().isBlank()) {
                        result.put(StockCodeNormalizer.normalizeStockCode(quote.getCode()), quote);
                    }
                }
            } catch (RuntimeException ex) {
                // 单批行情失败不拖垮整页，对应持仓标记为不可用
                log.warn("portfolio_quote_batch_failed batchSize={} message={}", batch.size(), ex.getMessage());
            }
        }
        return result;
    }

    /** 单个规范代码的日 K 读取结果；closeByDate 为 null 表示不可用，非 null 时由同一股票的多笔持仓共用。 */
    private record RiskSeriesLoadResult(
            NavigableMap<LocalDate, BigDecimal> closeByDate,
            boolean stale,
            LocalDate asOf,
            KLineQueryResult queryResult,
            boolean usable,
            String failureReason) {

        private static RiskSeriesLoadResult unavailable(String failureReason) {
            return new RiskSeriesLoadResult(null, false, null, null, false, failureReason);
        }
    }

    private record SubmittedRiskTask(
            String stockCode, Future<RiskSeriesLoadResult> future) {
    }

    private record RiskSeriesBatch(
            List<PortfolioRiskCalculator.StockPriceSeries> series,
            List<String> excludedStockCodes,
            List<String> staleStockCodes,
            LocalDate asOf, List<PortfolioRiskDataBO> details) {
    }
}
