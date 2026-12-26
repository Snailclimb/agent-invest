package com.agentinvest.market.config;

import com.agentinvest.market.quote.EastMoneyIndexQuoteDataSource;
import com.agentinvest.security.OutboundHttpClientFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.datasource.BaiduKLineDataSource;
import com.stock.crawler.datasource.EastMoneyDataSource;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.datasource.SinaDataSource;
import com.stock.crawler.datasource.TencentDataSource;
import com.stock.crawler.service.AStockDataClient;
import com.stock.crawler.service.DefaultAStockDataClient;
import com.stock.crawler.service.FinancialService;
import com.stock.crawler.service.HotTrendService;
import com.stock.crawler.service.LongHuBangService;
import com.stock.crawler.service.ResearchReportService;
import com.stock.crawler.service.StockIntelligenceService;
import com.stock.crawler.service.StockMarketService;
import com.stock.crawler.service.StockRankService;
import com.stock.crawler.service.TechnicalIndicatorService;
import com.stock.crawler.service.TradingCalendarService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 行情数据模块 Spring 配置
 * 将 stock-crawler 的纯 Java 数据源注册为 Spring Bean
 */
@Configuration
public class MarketDataConfig {

    @Bean
    public MarketDataSource tencentDataSource() {
        return new TencentDataSource();
    }

    @Bean
    public MarketDataSource eastMoneyIndexQuoteDataSource(
            OutboundHttpClientFactory httpClientFactory,
            ObjectMapper objectMapper) {
        return new EastMoneyIndexQuoteDataSource(httpClientFactory, objectMapper);
    }

    @Bean
    public MarketDataSource baiduKLineDataSource() {
        return new BaiduKLineDataSource();
    }

    @Bean
    public MarketDataSource sinaDataSource() {
        return new SinaDataSource();
    }

    @Bean
    public MarketDataSource eastMoneyDataSource() {
        return new EastMoneyDataSource();
    }

    @Bean
    public TechnicalIndicatorService technicalIndicatorService() {
        return new TechnicalIndicatorService();
    }

    @Bean
    public StockMarketService stockMarketService(
            List<MarketDataSource> dataSources,
            TechnicalIndicatorService technicalIndicatorService) {
        return new StockMarketService(dataSources, technicalIndicatorService);
    }

    @Bean
    public LongHuBangService longHuBangService() {
        return new LongHuBangService();
    }

    @Bean
    public StockRankService stockRankService() {
        return new StockRankService();
    }

    @Bean
    public HotTrendService hotTrendService() {
        return new HotTrendService();
    }

    @Bean
    public FinancialService financialService() {
        return new FinancialService();
    }

    @Bean
    public ResearchReportService researchReportService() {
        return new ResearchReportService();
    }

    @Bean
    public StockIntelligenceService stockIntelligenceService() {
        return new StockIntelligenceService();
    }

    @Bean
    public TradingCalendarService tradingCalendarService() {
        return new TradingCalendarService();
    }

    @Bean
    public AStockDataClient aStockDataClient(
            StockMarketService stockMarketService,
            TechnicalIndicatorService technicalIndicatorService,
            FinancialService financialService,
            ResearchReportService researchReportService,
            StockIntelligenceService stockIntelligenceService,
            TradingCalendarService tradingCalendarService) {
        return new DefaultAStockDataClient(stockMarketService, technicalIndicatorService,
                financialService, researchReportService, stockIntelligenceService,
                tradingCalendarService);
    }
}
