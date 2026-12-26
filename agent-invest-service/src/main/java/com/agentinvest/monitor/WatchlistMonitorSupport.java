package com.agentinvest.monitor;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.agentinvest.watchlist.mapper.WatchlistStockMapper;
import com.stock.crawler.model.StockQuote;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class WatchlistMonitorSupport {

    private final WatchlistStockMapper watchlistStockMapper;
    private final MarketDataService marketDataService;

    public List<WatchlistStock> loadUserWatchlistStocks(Long userId) {
        List<WatchlistStock> rows = watchlistStockMapper.selectAllByUserId(userId);
        Map<String, WatchlistStock> unique = new LinkedHashMap<>();
        for (WatchlistStock row : rows) {
            String code = row.getStockCode();
            if (code != null && !code.isBlank()) {
                unique.putIfAbsent(code.toLowerCase(), row);
            }
        }
        return List.copyOf(unique.values());
    }

    public List<StockQuote> fetchQuotes(List<WatchlistStock> stocks) {
        List<String> codes = stocks.stream()
                .map(stock -> StockCodeNormalizer.normalizeStockCode(stock.getStockCode()))
                .filter(code -> !code.isBlank())
                .distinct()
                .toList();
        List<StockQuote> quotes = new ArrayList<>();
        // QuoteService 单次最多接受 200 个唯一代码，超限直接抛错，因此按上限分批顺序请求。
        for (int start = 0; start < codes.size(); start += QuoteService.MAX_CODES_PER_REQUEST) {
            List<String> batch = codes.subList(
                    start, Math.min(start + QuoteService.MAX_CODES_PER_REQUEST, codes.size()));
            List<StockQuote> fetched;
            try {
                fetched = marketDataService.getRealTimeQuotes(batch);
            } catch (RuntimeException ex) {
                log.warn("watchlist_monitor_batch_quote_failed from={} size={} error={}",
                        start, batch.size(), ex.getMessage());
                fetched = batch.stream().map(this::fetchQuoteSafely).toList();
            }
            for (StockQuote quote : fetched) {
                if (quote != null && quote.getChangePercent() != null) {
                    quotes.add(quote);
                }
            }
        }
        return List.copyOf(quotes);
    }

    private StockQuote fetchQuoteSafely(String stockCode) {
        try {
            return marketDataService.getQuote(stockCode);
        } catch (RuntimeException ex) {
            log.debug("watchlist_monitor_quote_failed stockCode={} error={}", stockCode, ex.getMessage());
            return null;
        }
    }

    public String formatPercent(BigDecimal value) {
        return value == null ? "-" : value.setScale(2, RoundingMode.HALF_UP) + "%";
    }

    public String formatPrice(BigDecimal value) {
        return value == null ? "-" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
