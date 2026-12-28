package com.agentinvest.market;

import com.agentinvest.market.health.DataSourceHealthService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.agentinvest.market.kline.KLineService;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.market.search.StockSearchService;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockBasicInfo;
import com.stock.crawler.service.AStockDataClient;
import com.stock.crawler.service.StockIntelligenceService;
import com.stock.crawler.service.TechnicalIndicatorService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MarketDataServiceTest {

    @Test
    void getPrimaryStockBasicInfo_leavesEnrichmentToWorkbench() {
        AStockDataClient client = mock(AStockDataClient.class);
        StockIntelligenceService intelligence = mock(StockIntelligenceService.class);
        var primary = DataResult.success(new StockBasicInfo(), "stock-info:tencent-first", 2L);
        when(client.getStockBasicInfo("sh600519")).thenReturn(primary);

        assertThat(service(client, intelligence).getPrimaryStockBasicInfo("sh600519")).isSameAs(primary);
        verifyNoInteractions(intelligence);
    }

    @Test
    void getStockBasicInfo_doesNotRepeatEastMoneyForStaticOnlyFallback() {
        AStockDataClient client = mock(AStockDataClient.class);
        StockIntelligenceService intelligence = mock(StockIntelligenceService.class);
        var company = new StockBasicInfo();
        company.setIndustry("食品饮料-饮料-白酒");
        company.setListDate("2001-08-27");
        var fallback = DataResult.success(company, "stock-info:eastmoney-limited-fallback", 10L);
        when(client.getStockBasicInfo("600519")).thenReturn(fallback);

        assertThat(service(client, intelligence).getStockBasicInfo("600519")).isSameAs(fallback);
        verifyNoInteractions(intelligence);
    }

    @Test
    void getStockBasicInfo_enrichesMissingProfileFieldsFromEastMoney() throws Exception {
        AStockDataClient client = mock(AStockDataClient.class);
        StockIntelligenceService stockIntelligenceService = mock(StockIntelligenceService.class);
        MarketDataService service = service(client, stockIntelligenceService);

        StockBasicInfo quoteInfo = new StockBasicInfo();
        quoteInfo.setCode("sh600519");
        quoteInfo.setName("贵州茅台");
        quoteInfo.setMarketCap(new BigDecimal("7250000000"));
        when(client.getStockBasicInfo("sh600519"))
                .thenReturn(DataResult.success(quoteInfo, "stock-info:tencent-first", 3L));

        StockBasicInfo eastMoneyInfo = new StockBasicInfo();
        eastMoneyInfo.setCode("600519");
        eastMoneyInfo.setIndustry("白酒");
        eastMoneyInfo.setListDate("2001-08-27");
        eastMoneyInfo.setFloatMarketCap(new BigDecimal("7200000000"));
        eastMoneyInfo.setTotalShares(new BigDecimal("1256197800"));
        eastMoneyInfo.setFloatShares(new BigDecimal("1256197800"));
        when(stockIntelligenceService.getStockBasicInfo("sh600519"))
                .thenReturn(eastMoneyInfo);

        DataResult<StockBasicInfo> result = service.getStockBasicInfo("sh600519");

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getSource()).isEqualTo("stock-info:tencent-first+eastmoney-enriched");
        assertThat(result.getData().getName()).isEqualTo("贵州茅台");
        assertThat(result.getData().getMarketCap()).isEqualByComparingTo("7250000000");
        assertThat(result.getData().getIndustry()).isEqualTo("白酒");
        assertThat(result.getData().getListDate()).isEqualTo("2001-08-27");
        assertThat(result.getData().getFloatMarketCap()).isEqualByComparingTo("7200000000");
        assertThat(result.getData().getTotalShares()).isEqualByComparingTo("1256197800");
        assertThat(result.getData().getFloatShares()).isEqualByComparingTo("1256197800");
        verify(stockIntelligenceService).getStockBasicInfo("sh600519");
    }

    @Test
    void getTechnicalIndicatorResultRejectsIncompleteWarmupWindow() {
        KLineService kLineService = mock(KLineService.class);
        TechnicalIndicatorService indicatorService = mock(TechnicalIndicatorService.class);
        when(kLineService.getKLineDataResult("sh600519", "day", 60))
                .thenReturn(KLineQueryResult.fresh(klines(42), "eastmoney"));
        MarketDataService service = service(
                mock(AStockDataClient.class),
                mock(StockIntelligenceService.class),
                kLineService,
                indicatorService);

        TechnicalIndicatorResult result = service.getTechnicalIndicatorResult("600519", 60);

        assertThat(result.status()).isEqualTo(TechnicalIndicatorResult.Status.INSUFFICIENT_DATA);
        assertThat(result.actualBars()).isEqualTo(42);
        assertThat(result.requiredBars()).isEqualTo(60);
        assertThat(result.indicators()).isNull();
        verifyNoInteractions(indicatorService);
    }

    private MarketDataService service(
            AStockDataClient client,
            StockIntelligenceService stockIntelligenceService) {
        return service(
                client,
                stockIntelligenceService,
                mock(KLineService.class),
                mock(TechnicalIndicatorService.class));
    }

    private MarketDataService service(
            AStockDataClient client,
            StockIntelligenceService stockIntelligenceService,
            KLineService kLineService,
            TechnicalIndicatorService technicalIndicatorService) {
        return new MarketDataService(
                mock(QuoteService.class),
                kLineService,
                mock(StockSearchService.class),
                technicalIndicatorService,
                mock(DataSourceHealthService.class),
                client,
                stockIntelligenceService);
    }

    private List<KLineData> klines(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> KLineData.builder()
                        .code("sh600519")
                        .date(LocalDate.of(2026, 7, 27).minusDays(count - index))
                        .close(BigDecimal.valueOf(100L + index))
                        .build())
                .toList();
    }
}
