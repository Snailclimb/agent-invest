package com.agentinvest.watchlist;

import com.agentinvest.common.util.StpUtils;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.watchlist.entity.WatchlistGroup;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.agentinvest.watchlist.mapper.WatchlistStockMapper;
import com.stock.crawler.model.StockQuote;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class WatchlistNameRepairTest {
    @Test
    void repairsSuccessfulBatchesAndKeepsUnavailableNamesEligibleForRetry() {
        var groups = mock(WatchlistGroupService.class);
        var stocks = mock(WatchlistStockService.class);
        var mapper = mock(WatchlistStockMapper.class);
        var market = mock(MarketDataService.class);
        var service = new WatchlistService(groups, stocks, null, null, null, market);
        var rows = new ArrayList<WatchlistStock>();
        var codes = new ArrayList<String>();
        for (int i = 0; i <= QuoteService.MAX_CODES_PER_REQUEST; i++) {
            var row = new WatchlistStock();
            row.setId((long) i);
            row.setStockCode("sh" + (600000 + i));
            row.setStockName("11");
            rows.add(row);
            codes.add(row.getStockCode());
        }
        when(groups.getOne(any(), eq(false))).thenReturn(new WatchlistGroup());
        when(stocks.getBaseMapper()).thenReturn(mapper);
        when(mapper.selectAllByUserId(7L)).thenReturn(rows);
        when(market.getRealTimeQuotes(codes.subList(0, QuoteService.MAX_CODES_PER_REQUEST)))
                .thenReturn(List.of(StockQuote.builder().code("sh600000").name("浦发银行").build()));
        when(market.getRealTimeQuotes(List.of(codes.getLast()))).thenThrow(new IllegalStateException("unavailable"));

        try (var auth = mockStatic(StpUtils.class)) {
            auth.when(StpUtils::getUserId).thenReturn(7L);
            var result = service.getAllStocks();
            assertThat(result.getFirst().getStockName()).isEqualTo("浦发银行");
            assertThat(result.getLast().getStockName()).isEqualTo(codes.getLast());
        }
        verify(mapper).selectAllByUserId(7L);
        verify(mapper).repairName(0L, "11", "浦发银行");
        verifyNoMoreInteractions(mapper);
    }
}
