package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.form.watchlist.AddStockForm;
import com.agentinvest.form.watchlist.CreateGroupForm;
import com.agentinvest.form.watchlist.ReorderStocksForm;
import com.agentinvest.form.watchlist.UpdateStockNotesForm;
import com.agentinvest.form.watchlist.UpdateStockPositionForm;
import com.agentinvest.vo.watchlist.WatchlistGroupVO;
import com.agentinvest.vo.watchlist.WatchlistStockVO;
import com.agentinvest.watchlist.WatchlistDomainService;
import com.agentinvest.watchlist.entity.WatchlistGroup;
import com.agentinvest.watchlist.entity.WatchlistStock;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * 自选股控制器
 */
@RestController
@RequestMapping("/api/watchlist")
@RequiredArgsConstructor
public class WatchlistController {

    private final WatchlistDomainService watchlistService;

    // ==================== 分组管理 ====================

    /**
     * 获取用户的自选股分组
     */
    @GetMapping("/groups")
    public Result<List<WatchlistGroupVO>> getGroups() {
        List<WatchlistGroup> groups = watchlistService.getUserGroups();
        return Result.success(groups.stream().map(this::toWatchlistGroupVO).toList());
    }

    /**
     * 创建分组
     */
    @PostMapping("/groups")
    public Result<WatchlistGroupVO> createGroup(@Valid @RequestBody CreateGroupForm form) {
        WatchlistGroup group = watchlistService.createGroup(form.getGroupName());
        return Result.success(toWatchlistGroupVO(group));
    }

    /**
     * 删除分组
     */
    @DeleteMapping("/groups/{groupId}")
    public Result<Void> deleteGroup(@PathVariable("groupId") Long groupId) {
        watchlistService.deleteGroup(groupId);
        return Result.success();
    }

    // ==================== 股票管理 ====================

    /**
     * 获取分组下的股票
     */
    @GetMapping("/groups/{groupId}/stocks")
    public Result<List<WatchlistStockVO>> getGroupStocks(@PathVariable("groupId") Long groupId) {
        List<WatchlistStock> stocks = watchlistService.getGroupStocks(groupId);
        return Result.success(stocks.stream().map(this::toWatchlistStockVO).toList());
    }

    /** Returns all stocks belonging to the current user without per-group fan-out. */
    @GetMapping("/stocks")
    public Result<List<WatchlistStockVO>> getAllStocks() {
        return Result.success(watchlistService.getAllStocks().stream()
                .map(this::toWatchlistStockVO)
                .toList());
    }

    /**
     * 添加股票到分组
     */
    @PostMapping("/groups/{groupId}/stocks")
    public Result<WatchlistStockVO> addStock(
            @PathVariable("groupId") Long groupId,
            @Valid @RequestBody AddStockForm form
    ) {
        WatchlistStock stock = watchlistService.addStock(
                groupId,
                form.getStockCode(),
                form.getStockName()
        );
        return Result.success(toWatchlistStockVO(stock));
    }

    /**
     * 分组内股票排序
     */
    @PutMapping("/groups/{groupId}/stocks/reorder")
    public Result<Void> reorderGroupStocks(
            @PathVariable("groupId") Long groupId,
            @Valid @RequestBody ReorderStocksForm form
    ) {
        watchlistService.reorderGroupStocks(groupId, form.getStockIds());
        return Result.success();
    }

    /**
     * 从分组移除股票
     */
    @DeleteMapping("/stocks/{stockId}")
    public Result<Void> removeStock(@PathVariable("stockId") Long stockId) {
        watchlistService.removeStock(stockId);
        return Result.success();
    }

    /**
     * 更新股票备注
     */
    @PutMapping("/stocks/{stockId}/notes")
    public Result<Void> updateStockNotes(
            @PathVariable("stockId") Long stockId,
            @Valid @RequestBody UpdateStockNotesForm form
    ) {
        watchlistService.updateStockNotes(stockId, form.getNotes());
        return Result.success();
    }

    @PutMapping("/stocks/{stockId}/position")
    public Result<Void> updateStockPosition(
            @PathVariable("stockId") Long stockId,
            @Valid @RequestBody UpdateStockPositionForm form
    ) {
        watchlistService.updateStockPosition(stockId, form.getCostPrice(), form.getVolume());
        return Result.success();
    }

    private WatchlistGroupVO toWatchlistGroupVO(WatchlistGroup group) {
        WatchlistGroup source = Objects.requireNonNull(group, "watchlist group must not be null");
        return WatchlistGroupVO.builder()
                .id(source.getId())
                .groupName(source.getGroupName())
                .sortOrder(source.getSortOrder())
                .createdAt(source.getCreatedAt())
                .build();
    }

    private WatchlistStockVO toWatchlistStockVO(WatchlistStock stock) {
        WatchlistStock source = Objects.requireNonNull(stock, "watchlist stock must not be null");
        return WatchlistStockVO.builder()
                .id(source.getId())
                .groupId(source.getGroupId())
                .stockCode(source.getStockCode())
                .stockName(source.getStockName())
                .notes(source.getNotes())
                .costPrice(source.getCostPrice())
                .volume(source.getVolume())
                .alertChangePercent(source.getAlertChangePercent())
                .alertPrice(source.getAlertPrice())
                .addedAt(source.getAddedAt())
                .build();
    }
}
