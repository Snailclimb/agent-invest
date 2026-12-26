package com.agentinvest.monitor;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.agentinvest.watchlist.mapper.WatchlistStockMapper;
import com.stock.crawler.model.StockQuote;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WatchlistMonitorSupportTest {

    private static final int MAX_CODES = QuoteService.MAX_CODES_PER_REQUEST;

    @Mock
    private WatchlistStockMapper watchlistStockMapper;

    @Mock
    private MarketDataService marketDataService;

    @InjectMocks
    private WatchlistMonitorSupport monitorSupport;

    @Captor
    private ArgumentCaptor<List<String>> batches;

    @Captor
    private ArgumentCaptor<String> singleCodes;

    @Test
    @DisplayName("loadUserWatchlistStocks queries once per user and keeps the first entity per case-insensitive code")
    void loadUserWatchlistStocks_singleQuery_dedupesAcrossGroupsAndSkipsBlankCodes() {
        WatchlistStock first = stock(1L, 11L, "sh600000");
        WatchlistStock pingan = stock(6L, 22L, "sz000001");
        WatchlistStock maotai = stock(8L, 33L, "sh600519");
        // 同一分组的行在 mapper 返回结果中连续，重复代码分散在不同分组。
        when(watchlistStockMapper.selectAllByUserId(7L)).thenReturn(List.of(
                first,
                stock(2L, 11L, ""),
                stock(3L, 22L, "SH600000"),
                stock(4L, 22L, null),
                stock(5L, 22L, "   "),
                pingan,
                stock(7L, 33L, "sz000001"),
                maotai));

        List<WatchlistStock> watchlist = monitorSupport.loadUserWatchlistStocks(7L);

        assertThat(watchlist).containsExactly(first, pingan, maotai);
        assertThat(watchlist.getFirst()).isSameAs(first);
        assertThatThrownBy(() -> watchlist.add(stock(9L, "sh600519")))
                .isInstanceOf(UnsupportedOperationException.class);
        verify(watchlistStockMapper, times(1)).selectAllByUserId(7L);
        verifyNoMoreInteractions(watchlistStockMapper);
    }

    @Test
    @DisplayName("loadUserWatchlistStocks returns an empty list when the user has no stocks")
    void loadUserWatchlistStocks_emptyResult_returnsEmptyList() {
        when(watchlistStockMapper.selectAllByUserId(7L)).thenReturn(List.of());

        assertThat(monitorSupport.loadUserWatchlistStocks(7L)).isEmpty();

        verify(watchlistStockMapper, times(1)).selectAllByUserId(7L);
        verifyNoMoreInteractions(watchlistStockMapper);
    }

    @Test
    @DisplayName("fetchQuotes skips the market service when no usable stock code exists")
    void fetchQuotes_emptyInput_returnsEmptyWithoutQuery() {
        assertThat(monitorSupport.fetchQuotes(List.of())).isEmpty();
        assertThat(monitorSupport.fetchQuotes(
                List.of(stock(1L, null), stock(2L, "  "), stock(3L, "")))).isEmpty();

        verifyNoInteractions(marketDataService);
    }

    @Test
    @DisplayName("fetchQuotes sends exactly one batch at the per-request limit without single-stock fallback")
    void fetchQuotes_exactlyLimit_singleBatchWithoutFallback() {
        List<String> codes = codes(MAX_CODES);
        when(marketDataService.getRealTimeQuotes(codes)).thenReturn(quotes(codes, "batch"));

        List<StockQuote> result = monitorSupport.fetchQuotes(stocks(codes));

        assertThat(result).extracting(StockQuote::getCode).containsExactlyElementsOf(codes);
        verify(marketDataService, times(1)).getRealTimeQuotes(codes);
        verify(marketDataService, never()).getQuote(anyString());
    }

    @Test
    @DisplayName("fetchQuotes splits limit+1 codes into 200+1 batches after global alias dedup")
    void fetchQuotes_overLimit_twoBatchesAndDedupesAliasAcrossBoundary() {
        List<String> codes = codes(MAX_CODES + 1);
        List<String> firstBatch = codes.subList(0, MAX_CODES);
        List<String> secondBatch = List.of(codes.get(MAX_CODES));
        List<WatchlistStock> watchlist = new ArrayList<>(stocks(firstBatch));
        // 别名排在尾部，若未在分批前全局去重会落入第二批。
        for (String alias : List.of("600000.SH", "SH600000", " 600000 ")) {
            watchlist.add(stock(-1L, alias));
        }
        watchlist.add(stock((long) MAX_CODES, codes.get(MAX_CODES)));
        when(marketDataService.getRealTimeQuotes(firstBatch)).thenReturn(quotes(firstBatch, "batch"));
        when(marketDataService.getRealTimeQuotes(secondBatch)).thenReturn(quotes(secondBatch, "batch"));

        List<StockQuote> result = monitorSupport.fetchQuotes(watchlist);

        assertThat(result).extracting(StockQuote::getCode).containsExactlyElementsOf(codes);
        assertThatThrownBy(() -> result.add(quote("sh600000", "0.5", "batch")))
                .isInstanceOf(UnsupportedOperationException.class);
        verify(marketDataService, times(2)).getRealTimeQuotes(batches.capture());
        assertThat(batches.getAllValues()).containsExactly(firstBatch, secondBatch);
        verify(marketDataService, never()).getQuote(anyString());
    }

    @Test
    @DisplayName("fetchQuotes drops null rows and null changePercent from a batch and does not retry missing codes")
    void fetchQuotes_partialBatchResult_filtersUnavailableWithoutRetry() {
        List<String> codes = codes(5);
        StockQuote first = quote(codes.get(0), "1.23", "batch");
        StockQuote last = quote(codes.get(4), "-0.5", "batch");
        when(marketDataService.getRealTimeQuotes(codes)).thenReturn(Arrays.asList(
                first, null, quote(codes.get(2), null, "batch"), last));

        List<StockQuote> result = monitorSupport.fetchQuotes(stocks(codes));

        assertThat(result).containsExactly(first, last);
        verify(marketDataService, times(1)).getRealTimeQuotes(codes);
        verify(marketDataService, never()).getQuote(anyString());
    }

    @Test
    @DisplayName("fetchQuotes does not fall back when a batch normally returns nothing")
    void fetchQuotes_emptyBatchResult_returnsEmptyWithoutFallback() {
        List<String> codes = codes(3);
        when(marketDataService.getRealTimeQuotes(codes)).thenReturn(List.of());

        assertThat(monitorSupport.fetchQuotes(stocks(codes))).isEmpty();

        verify(marketDataService, times(1)).getRealTimeQuotes(codes);
        verify(marketDataService, never()).getQuote(anyString());
    }

    @Test
    @DisplayName("fetchQuotes falls back per stock only for the batch that threw")
    void fetchQuotes_batchFailure_fallsBackForThatBatchOnly() {
        List<String> codes = codes(2 * MAX_CODES + 1);
        List<String> firstBatch = codes.subList(0, MAX_CODES);
        List<String> failedBatch = codes.subList(MAX_CODES, 2 * MAX_CODES);
        List<String> lastBatch = List.of(codes.get(2 * MAX_CODES));
        when(marketDataService.getRealTimeQuotes(firstBatch)).thenReturn(quotes(firstBatch, "batch"));
        when(marketDataService.getRealTimeQuotes(failedBatch)).thenThrow(new IllegalStateException("unavailable"));
        when(marketDataService.getRealTimeQuotes(lastBatch)).thenReturn(quotes(lastBatch, "batch"));
        when(marketDataService.getQuote(anyString()))
                .thenAnswer(invocation -> quote(invocation.getArgument(0), "0.5", "single"));

        List<StockQuote> result = monitorSupport.fetchQuotes(stocks(codes));

        assertThat(result).extracting(StockQuote::getCode).containsExactlyElementsOf(codes);
        assertThat(result.subList(0, MAX_CODES)).extracting(StockQuote::getSource).containsOnly("batch");
        assertThat(result.subList(MAX_CODES, 2 * MAX_CODES)).extracting(StockQuote::getSource).containsOnly("single");
        assertThat(result.subList(2 * MAX_CODES, result.size())).extracting(StockQuote::getSource).containsOnly("batch");
        verify(marketDataService, times(MAX_CODES)).getQuote(singleCodes.capture());
        assertThat(singleCodes.getAllValues()).containsExactlyElementsOf(failedBatch);
    }

    @Test
    @DisplayName("fetchQuotes keeps other quotes and their order when single-stock fallback fails")
    void fetchQuotes_singleStockFailure_keepsOtherQuotesInOrder() {
        List<String> codes = codes(6);
        StockQuote first = quote(codes.get(0), "1", "single");
        StockQuote fifth = quote(codes.get(4), "2", "single");
        StockQuote last = quote(codes.get(5), "3", "single");
        when(marketDataService.getRealTimeQuotes(codes)).thenThrow(new IllegalStateException("unavailable"));
        when(marketDataService.getQuote(codes.get(0))).thenReturn(first);
        when(marketDataService.getQuote(codes.get(1))).thenThrow(new IllegalStateException("boom"));
        when(marketDataService.getQuote(codes.get(2))).thenReturn(null);
        when(marketDataService.getQuote(codes.get(3))).thenReturn(quote(codes.get(3), null, "single"));
        when(marketDataService.getQuote(codes.get(4))).thenReturn(fifth);
        when(marketDataService.getQuote(codes.get(5))).thenReturn(last);

        List<StockQuote> result = monitorSupport.fetchQuotes(stocks(codes));

        assertThat(result).containsExactly(first, fifth, last);
        verify(marketDataService, times(6)).getQuote(singleCodes.capture());
        assertThat(singleCodes.getAllValues()).containsExactlyElementsOf(codes);
    }

    private WatchlistStock stock(Long id, String code) {
        return stock(id, null, code);
    }

    private WatchlistStock stock(Long id, Long groupId, String code) {
        WatchlistStock stock = new WatchlistStock();
        stock.setId(id);
        stock.setGroupId(groupId);
        stock.setStockCode(code);
        return stock;
    }

    private StockQuote quote(String code, String changePercent, String source) {
        return StockQuote.builder()
                .code(code)
                .changePercent(changePercent == null ? null : new BigDecimal(changePercent))
                .source(source)
                .build();
    }

    private List<StockQuote> quotes(List<String> codes, String source) {
        return codes.stream().map(code -> quote(code, "0.5", source)).toList();
    }

    private List<String> codes(int count) {
        return IntStream.range(0, count).mapToObj(index -> "sh" + (600000 + index)).toList();
    }

    private List<WatchlistStock> stocks(List<String> codes) {
        return IntStream.range(0, codes.size())
                .mapToObj(index -> stock((long) index, codes.get(index)))
                .toList();
    }
}
