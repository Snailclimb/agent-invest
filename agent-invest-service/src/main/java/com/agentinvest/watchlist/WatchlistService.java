package com.agentinvest.watchlist;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.sentiment.stream.StockCrawlStreamProducer;
import com.agentinvest.watchlist.entity.WatchlistGroup;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.agentinvest.watchlist.mapper.WatchlistGroupMapper;
import com.agentinvest.watchlist.mapper.WatchlistStockMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 自选股服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WatchlistService implements WatchlistDomainService {

    private final WatchlistGroupService groupService;
    private final WatchlistStockService stockService;
    private final StockCrawlStreamProducer stockCrawlStreamProducer;
    private final StringRedisTemplate redisTemplate;
    private final TransactionTemplate transactionTemplate;
    private final MarketDataService marketDataService;

    private static final Set<String> SINA_SUGGEST_TYPE_CODES = Set.of("11", "12", "13", "14", "15");
    
    private static final String DEFAULT_GROUP_NAME = "默认关注";
    private static final String WATCHLIST_INIT_LOCK_PREFIX = "lock:watchlist:init:";
    private static final List<DefaultStockBO> DEFAULT_STOCKS = List.of(
            new DefaultStockBO("sh600519", "贵州茅台"),
            new DefaultStockBO("sz002594", "比亚迪"),
            new DefaultStockBO("sz300750", "宁德时代"),
            new DefaultStockBO("sh601318", "中国平安"),
            new DefaultStockBO("sz000858", "五粮液")
    );

    // ==================== 分组管理 ====================

    /**
     * 获取用户的自选股分组
     */
    @Override
    public List<WatchlistGroup> getUserGroups() {
        Long userId = StpUtils.getUserId();
        initializeDefaultWatchlist(userId);
        return groupService.list(new LambdaQueryWrapper<WatchlistGroup>()
                .eq(WatchlistGroup::getUserId, userId)
                .orderByAsc(WatchlistGroup::getSortOrder));
    }

    /**
     * 创建分组
     */
    @Override
    public WatchlistGroup createGroup(String groupName) {
        Long userId = StpUtils.getUserId();

        WatchlistGroup group = new WatchlistGroup();
        group.setUserId(userId);
        group.setGroupName(groupName);
        group.setSortOrder(0);
        group.setCreatedAt(java.time.LocalDateTime.now());

        groupService.save(group);
        return group;
    }

    /**
     * 初始化用户默认自选股（幂等，使用分布式锁防止并发竞态）
     */
    @Override
    public void initializeDefaultWatchlist(Long userId) {
        // 先快速检查是否已存在，避免不必要的锁竞争
        WatchlistGroup existingGroup = groupService.getOne(new LambdaQueryWrapper<WatchlistGroup>()
                .eq(WatchlistGroup::getUserId, userId)
                .eq(WatchlistGroup::getGroupName, DEFAULT_GROUP_NAME)
                .last("LIMIT 1"), false);
        if (existingGroup != null) {
            return;
        }

        // 使用 Redis 分布式锁防止并发创建
        String lockKey = WATCHLIST_INIT_LOCK_PREFIX + userId;
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(lockKey, "1", Duration.ofSeconds(10));

        if (!Boolean.TRUE.equals(acquired)) {
            log.debug("watchlist_init_lock_contention userId={}", userId);
            return;
        }

        try {
            // Double-check: 获取锁后再次检查
            existingGroup = groupService.getOne(new LambdaQueryWrapper<WatchlistGroup>()
                    .eq(WatchlistGroup::getUserId, userId)
                    .eq(WatchlistGroup::getGroupName, DEFAULT_GROUP_NAME)
                    .last("LIMIT 1"), false);
            if (existingGroup != null) {
                return;
            }

            doInitializeDefaultWatchlist(userId);
        } finally {
            redisTemplate.delete(lockKey);
        }
    }

    /**
     * 创建默认分组并插入初始股票
     * 注: Spring AOP 基于代理，同一类内部调用不会触发 @Transactional，
     * 因此使用 TransactionTemplate 编程式事务确保原子性。
     */
    private void doInitializeDefaultWatchlist(Long userId) {
        transactionTemplate.executeWithoutResult(status -> {
            WatchlistGroup defaultGroup = new WatchlistGroup();
            defaultGroup.setUserId(userId);
            defaultGroup.setGroupName(DEFAULT_GROUP_NAME);
            defaultGroup.setSortOrder(0);
            defaultGroup.setCreatedAt(LocalDateTime.now());
            groupService.save(defaultGroup);
            log.info("watchlist_default_group_initialized userId={} groupId={}", userId, defaultGroup.getId());

            Long defaultGroupId = defaultGroup.getId();
            LocalDateTime now = LocalDateTime.now();
            List<WatchlistStock> initialStocks = DEFAULT_STOCKS.stream()
                    .map(stock -> {
                        WatchlistStock entity = new WatchlistStock();
                        entity.setGroupId(defaultGroupId);
                        entity.setStockCode(stock.stockCode());
                        entity.setStockName(stock.stockName());
                        entity.setAddedAt(now);
                        return entity;
                    })
                    .collect(java.util.stream.Collectors.toList());
            if (!initialStocks.isEmpty()) {
                stockService.saveBatch(initialStocks);
                log.info("watchlist_default_stocks_initialized userId={} groupId={} stockCount={}",
                        userId, defaultGroupId, initialStocks.size());
            }
        });
    }

    /**
     * 兼容旧调用方：保留原方法名
     */
    @Override
    public void initializeDefaultWatchlistIfEmpty(Long userId) {
        initializeDefaultWatchlist(userId);
    }

    /**
     * 删除分组
     */
    @Transactional(rollbackFor = Exception.class)
    @Override
    public void deleteGroup(Long groupId) {
        WatchlistGroup group = groupService.getById(groupId);
        if (group == null || !group.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "分组不存在或无权限删除");
        }

        // 删除分组下的所有股票
        stockService.remove(new LambdaQueryWrapper<WatchlistStock>()
                .eq(WatchlistStock::getGroupId, groupId));

        // 删除分组
        boolean removed = groupService.removeById(groupId);
        if (!removed) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "删除分组失败");
        }
    }

    // ==================== 股票管理 ====================

    /**
     * 获取分组下的股票
     */
    @Override
    public List<WatchlistStock> getGroupStocks(Long groupId) {
        WatchlistGroup group = groupService.getById(groupId);
        if (group == null || !group.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "分组不存在或无权限访问");
        }
        return repairLegacyStockNames(stockService.list(new LambdaQueryWrapper<WatchlistStock>()
                .eq(WatchlistStock::getGroupId, groupId)
                .orderByDesc(WatchlistStock::getAddedAt)));
    }

    @Override
    public List<WatchlistStock> getAllStocks() {
        Long userId = StpUtils.getUserId();
        initializeDefaultWatchlist(userId);
        return repairLegacyStockNames(stockService.getBaseMapper().selectAllByUserId(userId));
    }

    private List<WatchlistStock> repairLegacyStockNames(List<WatchlistStock> stocks) {
        var affected = stocks.stream()
                .filter(stock -> stock.getStockName() != null && SINA_SUGGEST_TYPE_CODES.contains(stock.getStockName()))
                .toList();
        if (affected.isEmpty()) {
            return stocks;
        }
        var codes = affected.stream().map(stock -> StockCodeNormalizer.normalizeStockCode(stock.getStockCode()))
                .distinct().toList();
        Map<String, String> names = new HashMap<>();
        for (int start = 0; start < codes.size(); start += QuoteService.MAX_CODES_PER_REQUEST) {
            List<String> batch = codes.subList(start, Math.min(start + QuoteService.MAX_CODES_PER_REQUEST, codes.size()));
            try {
                for (var quote : marketDataService.getRealTimeQuotes(batch)) {
                    String name = quote.getName();
                    String code = StockCodeNormalizer.normalizeStockCode(quote.getCode());
                    if (name != null && !name.isBlank() && !SINA_SUGGEST_TYPE_CODES.contains(name.trim())
                            && !code.equals(StockCodeNormalizer.normalizeStockCode(name))) {
                        names.put(code, name.trim());
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("watchlist_name_lookup_failed count={} reason={}", batch.size(), ex.getClass().getSimpleName());
            }
        }
        for (WatchlistStock stock : affected) {
            String name = names.get(StockCodeNormalizer.normalizeStockCode(stock.getStockCode()));
            if (name == null) {
                // 保留库内标记，下次有行情时再修复。
                stock.setStockName(stock.getStockCode());
            } else {
                stockService.getBaseMapper().repairName(stock.getId(), stock.getStockName(), name);
                stock.setStockName(name);
            }
        }
        return stocks;
    }

    /**
     * 添加股票到分组
     */
    @Override
    public WatchlistStock addStock(Long groupId, String stockCode, String stockName) {
        // 检查分组权限
        WatchlistGroup group = groupService.getById(groupId);
        if (group == null || !group.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "分组不存在或无权限");
        }

        String normalizedCode = stockCode == null ? "" : stockCode.trim().toLowerCase();
        String normalizedName = stockName == null ? "" : stockName.trim();
        if (SINA_SUGGEST_TYPE_CODES.contains(normalizedName)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "股票名称无效，请重新搜索后添加");
        }
        if (normalizedName.isBlank()) {
            // 名称兜底：至少保证前端展示有名称，不出现空白
            normalizedName = normalizedCode;
        }

        // 检查是否已存在
        long count = stockService.count(new LambdaQueryWrapper<WatchlistStock>()
                .eq(WatchlistStock::getGroupId, groupId)
                .eq(WatchlistStock::getStockCode, normalizedCode));
        if (count > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "股票已存在于该分组中");
        }

        WatchlistStock stock = new WatchlistStock();
        stock.setGroupId(groupId);
        stock.setStockCode(normalizedCode);
        stock.setStockName(normalizedName);
        stock.setAddedAt(java.time.LocalDateTime.now());

        try {
            stockService.save(stock);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException(ResultCode.CONFLICT, "股票已存在于该分组中");
        }

        // 发送消息到 Redis Stream，触发异步爬取舆情数据
        stockCrawlStreamProducer.sendCrawlTask(normalizedCode, normalizedName);
        log.info("watchlist_stock_added groupId={} stockCode={} stockName={}", groupId, normalizedCode, normalizedName);

        return stock;
    }

    /**
     * 分组内股票排序（按前端传入顺序）
     */
    @Transactional(rollbackFor = Exception.class)
    @Override
    public void reorderGroupStocks(Long groupId, List<Long> stockIds) {
        if (stockIds == null || stockIds.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "排序列表不能为空");
        }
        WatchlistGroup group = groupService.getById(groupId);
        if (group == null || !group.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "分组不存在或无权限访问");
        }
        List<WatchlistStock> stocks = stockService.list(new LambdaQueryWrapper<WatchlistStock>()
                .eq(WatchlistStock::getGroupId, groupId));
        if (stocks.size() != stockIds.size()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "排序数据与分组股票数量不一致");
        }
        Map<Long, WatchlistStock> stockMap = stocks.stream()
                .collect(Collectors.toMap(WatchlistStock::getId, item -> item));
        if (!stockMap.keySet().containsAll(stockIds)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "排序数据存在非法股票");
        }

        LocalDateTime baseTime = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        int size = stockIds.size();
        List<WatchlistStock> reorderedStocks = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Long stockId = stockIds.get(i);
            WatchlistStock stock = stockMap.get(stockId);
            if (stock == null) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "排序数据存在非法股票");
            }
            // 查询按 added_at DESC 排序，保持前端顺序需要首项拥有更晚时间
            stock.setAddedAt(baseTime.plusSeconds(size - i));
            reorderedStocks.add(stock);
        }
        boolean updated = stockService.updateBatchById(reorderedStocks);
        if (!updated) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "更新自选股排序失败");
        }
    }

    /**
     * 从分组移除股票
     */
    @Override
    public void removeStock(Long stockId) {
        WatchlistStock stock = stockService.getById(stockId);
        if (stock == null) {
            throw new BusinessException(ResultCode.STOCK_NOT_FOUND, "股票不存在");
        }

        // 检查分组权限
        WatchlistGroup group = groupService.getById(stock.getGroupId());
        if (group == null || !group.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "股票不存在或无权限删除");
        }

        boolean removed = stockService.removeById(stockId);
        if (!removed) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "移除股票失败");
        }
    }

    /**
     * 更新股票备注
     */
    @Override
    public void updateStockNotes(Long stockId, String notes) {
        WatchlistStock stock = stockService.getById(stockId);
        if (stock == null) {
            throw new BusinessException(ResultCode.STOCK_NOT_FOUND, "股票不存在");
        }

        // 检查分组权限
        WatchlistGroup group = groupService.getById(stock.getGroupId());
        if (group == null || !group.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "股票不存在或无权限修改");
        }

        stock.setNotes(notes);
        boolean updated = stockService.updateById(stock);
        if (!updated) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "更新股票备注失败");
        }
    }

    @Override
    public void updateStockPosition(Long stockId, java.math.BigDecimal costPrice, Long volume) {
        WatchlistStock stock = stockService.getById(stockId);
        if (stock == null) {
            throw new BusinessException(ResultCode.STOCK_NOT_FOUND, "股票不存在");
        }
        WatchlistGroup group = groupService.getById(stock.getGroupId());
        if (group == null || !group.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "股票不存在或无权限修改");
        }
        stock.setCostPrice(costPrice);
        stock.setVolume(volume);
        if (!stockService.updateById(stock)) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "更新持仓信息失败");
        }
    }

    /**
     * 查找用户在某只股票上设置了成本价的持仓记录（跨所有分组，取第一条）。
     */
    @Override
    public WatchlistStock findPositionWithCost(Long userId, String stockCode) {
        List<Long> groupIds = groupService.list(new LambdaQueryWrapper<WatchlistGroup>()
                        .eq(WatchlistGroup::getUserId, userId))
                .stream().map(WatchlistGroup::getId).toList();
        if (groupIds.isEmpty()) {
            return null;
        }
        return stockService.getOne(new LambdaQueryWrapper<WatchlistStock>()
                .in(WatchlistStock::getGroupId, groupIds)
                .eq(WatchlistStock::getStockCode, stockCode)
                .isNotNull(WatchlistStock::getCostPrice)
                .last("LIMIT 1"), false);
    }
}

@Service
@RequiredArgsConstructor
class WatchlistGroupService extends ServiceImpl<WatchlistGroupMapper, WatchlistGroup> {
}

@Service
@RequiredArgsConstructor
class WatchlistStockService extends ServiceImpl<WatchlistStockMapper, WatchlistStock> {
}

record DefaultStockBO(String stockCode, String stockName) {
}
