package com.agentinvest.market;

import com.agentinvest.market.health.DataSourceHealthService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.agentinvest.market.kline.KLineService;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.market.search.StockSearchService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.stock.crawler.model.AnnouncementItem;
import com.stock.crawler.model.ConceptBlockResult;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.FinancialIndicator;
import com.stock.crawler.model.FundFlowPoint;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.MarketBreadthSnapshot;
import com.stock.crawler.model.MarketLimitPools;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.ResearchReport;
import com.stock.crawler.model.ShareholderConcentration;
import com.stock.crawler.model.StockBasicInfo;
import com.stock.crawler.model.StockCapabilitySnapshot;
import com.stock.crawler.model.StockQuote;
import com.stock.crawler.model.TechnicalIndicators;
import com.stock.crawler.model.TradingCalendarSnapshot;
import com.stock.crawler.service.AStockDataClient;
import com.stock.crawler.service.StockIntelligenceService;
import com.stock.crawler.service.TechnicalIndicatorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * 行情数据服务（门面类）
 * 聚合多个子服务，对外提供统一的数据访问接口
 * 
 * <p>遵循 ISP（接口隔离原则），将原有的大型服务拆分为：</p>
 * <ul>
 *   <li>{@link QuoteService} - 实时行情服务</li>
 *   <li>{@link KLineService} - K 线数据服务</li>
 *   <li>{@link StockSearchService} - 股票搜索服务</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MarketDataService {

    public static final int REQUIRED_TECHNICAL_INDICATOR_BARS = 60;

    private final QuoteService quoteService;
    private final KLineService klineService;
    private final StockSearchService searchService;
    private final TechnicalIndicatorService technicalIndicatorService;
    private final DataSourceHealthService healthService;
    private final AStockDataClient aStockDataClient;
    private final StockIntelligenceService stockIntelligenceService;

    /**
     * 获取实时行情
     *
     * @param stockCodes 股票代码列表
     * @return 行情列表
     */
    public List<StockQuote> getRealTimeQuotes(List<String> stockCodes) {
        return quoteService.getRealTimeQuotes(stockCodes);
    }

    /**
     * 获取单个股票行情
     *
     * @param stockCode 股票代码
     * @return 行情数据
     */
    public StockQuote getQuote(String stockCode) {
        return quoteService.getQuote(stockCode);
    }

    /**
     * 获取保留数据源元信息的单股行情结果。
     *
     * <p>该方法有意直连 {@link AStockDataClient}，避免 {@link QuoteService#getQuote(String)}
     * 将上游失败和空结果都折叠为 {@code null}。需要来源与失败语义的聚合场景应使用本方法。</p>
     *
     * @param stockCode 股票代码
     * @return 包含来源、耗时与失败原因的行情结果
     */
    public DataResult<StockQuote> getQuoteResult(String stockCode) {
        return aStockDataClient.getQuote(stockCode);
    }

    /**
     * 获取 K 线数据
     *
     * @param stockCode 股票代码
     * @param period    周期（day/week/month/year）
     * @param days      天数
     * @return K 线数据列表
     */
    public List<KLineData> getKLineData(String stockCode, String period, int days) {
        return klineService.getKLineData(stockCode, period, days);
    }

    /**
     * 获取带来源、新鲜度和数据日期的 K 线结果。
     */
    public KLineQueryResult getKLineDataResult(String stockCode, String period, int days) {
        return klineService.getKLineDataResult(stockCode, period, days);
    }

    public KLineQueryResult getUnadjustedKLineDataResult(String stockCode, String period, int days) {
        return klineService.getUnadjustedKLineDataResult(stockCode, period, days);
    }

    /**
     * 获取指定月份的 A 股交易日历。
     */
    public DataResult<TradingCalendarSnapshot> getTradingCalendar(YearMonth month) {
        return aStockDataClient.getTradingCalendar(month);
    }

    /**
     * 获取全市场广度快照。
     */
    public DataResult<MarketBreadthSnapshot> getMarketBreadth() {
        return aStockDataClient.getMarketBreadth();
    }

    public DataResult<MarketLimitPools> getLimitPools(LocalDate tradeDate) {
        return aStockDataClient.getLimitPools(tradeDate);
    }

    /**
     * 获取技术指标
     *
     * @param stockCode 股票代码
     * @param days      天数
     * @return 技术指标
     */
    public TechnicalIndicators getTechnicalIndicators(String stockCode, int days) {
        return getTechnicalIndicatorResult(stockCode, days).indicators();
    }

    /**
     * 获取技术指标，并显式区分无数据、样本不足和计算失败。
     */
    public TechnicalIndicatorResult getTechnicalIndicatorResult(String stockCode, int days) {
        String normalizedCode = StockCodeNormalizer.normalizeStockCode(stockCode);
        KLineQueryResult kLineResult = klineService.getKLineDataResult(normalizedCode, "day", days);
        List<KLineData> klineData = kLineResult.data();
        if (klineData.isEmpty()) {
            return TechnicalIndicatorResult.noData(
                    days,
                    REQUIRED_TECHNICAL_INDICATOR_BARS,
                    kLineResult.stale(),
                    kLineResult.source(),
                    kLineResult.asOf());
        }
        if (klineData.size() < REQUIRED_TECHNICAL_INDICATOR_BARS) {
            return TechnicalIndicatorResult.insufficient(
                    days,
                    klineData.size(),
                    REQUIRED_TECHNICAL_INDICATOR_BARS,
                    kLineResult.stale(),
                    kLineResult.source(),
                    kLineResult.asOf());
        }
        TechnicalIndicators indicators = technicalIndicatorService.calculate(klineData);
        if (indicators == null) {
            return TechnicalIndicatorResult.calculationFailed(
                    days,
                    klineData.size(),
                    REQUIRED_TECHNICAL_INDICATOR_BARS,
                    kLineResult.stale(),
                    kLineResult.source(),
                    kLineResult.asOf());
        }
        return TechnicalIndicatorResult.success(
                indicators,
                days,
                klineData.size(),
                REQUIRED_TECHNICAL_INDICATOR_BARS,
                kLineResult.stale(),
                kLineResult.source(),
                kLineResult.asOf());
    }

    /**
     * 搜索股票
     *
     * @param keyword 搜索关键词（股票代码或名称）
     * @return 匹配的股票列表
     */
    public List<StockQuote> searchStock(String keyword) {
        return searchService.searchStock(keyword);
    }

    /**
     * 获取数据源健康状态（暴露给 Controller 使用）
     *
     * @return 数据源健康状态列表
     */
    public List<DataSourceHealthService.DataSourceHealthStatus> getDataSourceHealthStatus() {
        return healthService.getAllHealthStatus();
    }

    /**
     * 获取统一能力快照，供 Agent 和 Web API 复用。
     */
    public DataResult<StockCapabilitySnapshot> getCapabilitySnapshot(String stockCode) {
        return aStockDataClient.getCapabilitySnapshot(stockCode);
    }

    /** 工作台需要单独记录补查结果，因此只取爬虫的首次结果，不在门面内再次补查。 */
    public DataResult<StockBasicInfo> getPrimaryStockBasicInfo(String stockCode) {
        return aStockDataClient.getStockBasicInfo(stockCode);
    }

    public DataResult<StockBasicInfo> getStockBasicInfo(String stockCode) {
        DataResult<StockBasicInfo> primary = getPrimaryStockBasicInfo(stockCode);
        if (!shouldEnrichStockBasicInfo(primary)) {
            return primary;
        }
        long startedAt = System.nanoTime();
        try {
            StockBasicInfo enriched = stockIntelligenceService.getStockBasicInfo(stockCode);
            mergeStockBasicInfo(primary.getData(), enriched);
            DataResult<StockBasicInfo> result = DataResult.success(
                    primary.getData(),
                    mergeSource(primary.getSource(), "eastmoney-enriched"),
                    primary.getElapsedMs() + elapsedMs(startedAt));
            result.setMessage("OK, enriched missing stock basic fields from EastMoney");
            result.setStale(primary.isStale());
            return result;
        } catch (Exception ex) {
            log.warn("stock_basic_info_enrichment_failed stockCode={} message={}",
                    stockCode, ex.getMessage());
            return primary;
        }
    }

    /**
     * 直接读取东财个股基础资料，用于补齐腾讯 quote 路径缺失的画像字段。
     */
    public DataResult<StockBasicInfo> getStockBasicInfoFromEastMoney(String stockCode) {
        long startedAt = System.nanoTime();
        String source = "stock-info:eastmoney-direct";
        try {
            StockBasicInfo info = stockIntelligenceService.getStockBasicInfo(stockCode);
            return DataResult.success(info, source, elapsedMs(startedAt));
        } catch (Exception ex) {
            log.warn("stock_basic_info_eastmoney_failed stockCode={} message={}",
                    stockCode, ex.getMessage());
            return DataResult.failure(source, ex.getMessage(), elapsedMs(startedAt));
        }
    }

    public DataResult<ConceptBlockResult> getConceptBlocks(String stockCode) {
        return aStockDataClient.getConceptBlocks(stockCode);
    }

    public DataResult<List<FundFlowPoint>> getFundFlowMinute(String stockCode) {
        return aStockDataClient.getFundFlowMinute(stockCode);
    }

    public DataResult<List<FundFlowPoint>> getFundFlowDaily(String stockCode, int limit) {
        return aStockDataClient.getFundFlowDaily(stockCode, limit);
    }

    public DataResult<List<FinancialIndicator>> getFinancialIndicators(String stockCode, int reportCount) {
        return aStockDataClient.getFinancialIndicators(stockCode, reportCount);
    }

    public DataResult<List<ShareholderConcentration>> getShareholderConcentration(String stockCode, int reportCount) {
        return aStockDataClient.getShareholderConcentration(stockCode, reportCount);
    }

    public DataResult<List<ResearchReport>> getResearchReports(String stockCode, int pageSize) {
        return aStockDataClient.getResearchReports(stockCode, pageSize);
    }

    public DataResult<List<MarketNewsItem>> getStockNews(String stockCode, int pageSize) {
        return aStockDataClient.getStockNews(stockCode, pageSize);
    }

    public DataResult<List<MarketNewsItem>> getGlobalNews(int pageSize) {
        return aStockDataClient.getGlobalNews(pageSize);
    }

    public DataResult<List<AnnouncementItem>> getAnnouncements(String stockCode, int pageSize) {
        return aStockDataClient.getAnnouncements(stockCode, pageSize);
    }

    /**
     * 股票基础信息行（用于数据库查询结果映射）
     * 保留用于向后兼容
     */
    @lombok.Data
    public static class StockBasicRow {
        private String tsCode;
        private String symbol;
        private String name;
        private String exchange;
    }

    private boolean shouldEnrichStockBasicInfo(DataResult<StockBasicInfo> result) {
        if (result == null || !result.isSuccess() || result.getData() == null) {
            return false;
        }
        // 东财公司概况可能只含静态字段，再次请求同一来源也无法补齐报价。
        if (result.getSource() != null && result.getSource().contains("eastmoney")) {
            return false;
        }
        StockBasicInfo data = result.getData();
        return !hasText(data.getIndustry())
                || !hasText(data.getListDate())
                || data.getTotalShares() == null
                || data.getFloatShares() == null
                || data.getFloatMarketCap() == null
                || data.getPrice() == null;
    }

    private void mergeStockBasicInfo(StockBasicInfo target, StockBasicInfo source) {
        if (target == null || source == null) {
            return;
        }
        if (!hasText(target.getCode())) {
            target.setCode(source.getCode());
        }
        if (!hasText(target.getName())) {
            target.setName(source.getName());
        }
        if (!hasText(target.getIndustry())) {
            target.setIndustry(source.getIndustry());
        }
        if (target.getTotalShares() == null) {
            target.setTotalShares(source.getTotalShares());
        }
        if (target.getFloatShares() == null) {
            target.setFloatShares(source.getFloatShares());
        }
        if (target.getMarketCap() == null) {
            target.setMarketCap(source.getMarketCap());
        }
        if (target.getFloatMarketCap() == null) {
            target.setFloatMarketCap(source.getFloatMarketCap());
        }
        if (!hasText(target.getListDate())) {
            target.setListDate(source.getListDate());
        }
        if (target.getPrice() == null) {
            target.setPrice(source.getPrice());
        }
    }

    private String mergeSource(String primarySource, String enrichmentSource) {
        if (!hasText(primarySource)) {
            return enrichmentSource;
        }
        return primarySource + "+" + enrichmentSource;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank() && !"-".equals(value.trim());
    }

    private long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000L;
    }
}
