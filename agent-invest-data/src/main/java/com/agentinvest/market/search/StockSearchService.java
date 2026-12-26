package com.agentinvest.market.search;

import com.agentinvest.market.mapper.StockBasicQueryMapper;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.StockQuote;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 股票搜索服务
 * 负责股票代码/名称搜索，优先从数据库查询，降级到数据源
 */
@Slf4j
@Service
public class StockSearchService {

    private final List<MarketDataSource> dataSources;
    private final StockBasicQueryMapper stockBasicQueryMapper;

    public StockSearchService(
            List<MarketDataSource> dataSources,
            StockBasicQueryMapper stockBasicQueryMapper) {
        this.dataSources = dataSources.stream()
                .sorted(Comparator.comparingInt(MarketDataSource::getPriority))
                .toList();
        this.stockBasicQueryMapper = stockBasicQueryMapper;
    }

    /**
     * 搜索股票
     *
     * @param keyword 搜索关键词（股票代码或名称）
     * @return 匹配的股票列表
     */
    public List<StockQuote> searchStock(String keyword) {
        List<StockQuote> dbResults = searchStockFromDatabase(keyword);
        if (!dbResults.isEmpty()) {
            return dbResults;
        }

        for (MarketDataSource dataSource : dataSources) {
            if (!dataSource.isAvailable()) {
                continue;
            }
            try {
                List<StockQuote> results = dataSource.searchStock(keyword);
                if (!results.isEmpty()) {
                    return results;
                }
            } catch (RuntimeException ex) {
                log.warn("market_data_source_search_failed source={} keyword={} message={}",
                        dataSource.getName(), keyword, ex.getMessage(), ex);
            }
        }
        return new ArrayList<>();
    }

    private List<StockQuote> searchStockFromDatabase(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return new ArrayList<>();
        }
        String normalizedKeyword = keyword.trim();
        String likeKeyword = "%" + normalizedKeyword + "%";
        try {
            return stockBasicQueryMapper.searchStocks(likeKeyword, normalizedKeyword, normalizedKeyword + ".%")
                    .stream()
                    .map(row -> StockQuote.builder()
                            .code(StockCodeNormalizer.toExchangePrefixedCode(
                                    row.getSymbol(), row.getExchange(), row.getTsCode()))
                            .name(row.getName())
                            .source("stock_basic")
                            .build())
                    .toList();
        } catch (RuntimeException ex) {
            log.warn("market_search_database_failed keyword={} message={}", normalizedKeyword, ex.getMessage(), ex);
            return new ArrayList<>();
        }
    }

}
