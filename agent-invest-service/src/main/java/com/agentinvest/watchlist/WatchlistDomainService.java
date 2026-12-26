package com.agentinvest.watchlist;

import com.agentinvest.watchlist.entity.WatchlistGroup;
import com.agentinvest.watchlist.entity.WatchlistStock;

import java.util.List;

/**
 * 自选股领域服务接口
 */
public interface WatchlistDomainService {

    List<WatchlistGroup> getUserGroups();

    WatchlistGroup createGroup(String groupName);

    void initializeDefaultWatchlist(Long userId);

    void initializeDefaultWatchlistIfEmpty(Long userId);

    void deleteGroup(Long groupId);

    List<WatchlistStock> getGroupStocks(Long groupId);

    /** Returns every stock owned by the current user in one query. */
    List<WatchlistStock> getAllStocks();

    WatchlistStock addStock(Long groupId, String stockCode, String stockName);

    void reorderGroupStocks(Long groupId, List<Long> stockIds);

    void removeStock(Long stockId);

    void updateStockNotes(Long stockId, String notes);

    void updateStockPosition(Long stockId, java.math.BigDecimal costPrice, Long volume);

    /**
     * 查找用户在某只股票上设置了成本价的持仓记录（跨所有分组，取第一条）。
     * 用于分析时注入持仓上下文。
     *
     * @param userId    用户 ID
     * @param stockCode 股票代码
     * @return 带成本价的持仓记录，不存在时返回 null
     */
    WatchlistStock findPositionWithCost(Long userId, String stockCode);
}
