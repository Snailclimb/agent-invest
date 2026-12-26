package com.agentinvest.market.config;

import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.service.StockMarketService;
import com.stock.crawler.service.TechnicalIndicatorService;
import com.stock.crawler.util.CrawlerRequestPolicy;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MarketDataConfigTest {

    @Test
    void stockMarketServiceUsesSpringManagedDataSources() {
        MarketDataSource source = mock(MarketDataSource.class);
        when(source.getName()).thenReturn("spring-managed");
        when(source.getPriority()).thenReturn(1);
        when(source.isAvailable()).thenReturn(true);
        when(source.supportsKLine("sz300750", "day")).thenReturn(true);
        when(source.maxDailyKLineBars()).thenReturn(1000);
        when(source.getKLineData(eq("sz300750"), eq("day"), eq(3), any(CrawlerRequestPolicy.class))).thenReturn(List.of(KLineData.builder()
                .code("sz300750")
                .date(LocalDate.of(2026, 7, 10))
                .open(BigDecimal.TEN)
                .high(BigDecimal.TEN)
                .low(BigDecimal.TEN)
                .close(BigDecimal.TEN)
                .period("day")
                .build()));
        MarketDataConfig config = new MarketDataConfig();

        StockMarketService service = config.stockMarketService(
                List.of(source), new TechnicalIndicatorService());

        assertFalse(service.getKLineData("sz300750", "day", 3).isEmpty());
        verify(source).supportsKLine("sz300750", "day");
        var policy = ArgumentCaptor.forClass(CrawlerRequestPolicy.class);
        verify(source).getKLineData(eq("sz300750"), eq("day"), eq(3), policy.capture());
        assertNotNull(policy.getValue().deadline());
        assertEquals(1, policy.getValue().maxAttempts());
    }
}
