package com.agentinvest.market;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Quality;
import static com.agentinvest.common.monitor.RuntimeObservations.outcome;
import static com.agentinvest.common.monitor.RuntimeObservations.source;

import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.agentinvest.market.infrastructure.ProviderBudget;
import com.agentinvest.market.calendar.MarketSessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.HotItem;
import com.stock.crawler.model.HotTrendResult;
import com.stock.crawler.model.LongHuBangItem;
import com.stock.crawler.model.MarketHotBoard;
import com.stock.crawler.model.MarketHotItem;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.StockRankItem;
import com.stock.crawler.service.HotTrendService;
import com.stock.crawler.service.LongHuBangService;
import com.stock.crawler.service.MarketNewsSource;
import com.stock.crawler.service.StockRankService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 市场快讯 Spring 服务包装类
 * 委托给 stock-crawler 的 MarketNewsService 实现核心抓取逻辑，
 * 本类仅在后台刷新 crawler，并让请求线程只读取最近成功快照。
 */
@Slf4j
@Service
public class MarketNewsService {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    static final String CACHE_KEY = "market:news:latest";
    static final String REFRESH_LEASE_KEY = "lease:market:news:refresh";
    private static final Duration SNAPSHOT_TTL = Duration.ofHours(24);
    private static final Duration REFRESH_LEASE_TTL = Duration.ofMinutes(4);
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final LongHuBangService longHuBangService;
    private final StockRankService stockRankService;
    private final HotTrendService hotTrendService;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;
    private final RedisLeaseService leaseService;
    private final RedisTokenBucketService tokenBucketService;
    private final RedisProviderConcurrencyService concurrencyService;
    private final com.stock.crawler.service.MarketNewsService delegate;
    private final MarketSessionService marketSessionService;
    private final Clock clock;
    private final AtomicReference<MarketNewsSnapshot> latest = new AtomicReference<>();
    private final AtomicBoolean refreshInProgress = new AtomicBoolean(false);
    private final Map<String, Instant> lastBoardRefresh = new ConcurrentHashMap<>();
    private final AtomicReference<Instant> lastNewsAttempt = new AtomicReference<>();
    private Executor refreshExecutor = Runnable::run;
    private MeterRegistry meterRegistry;

    @Autowired
    void setRefreshExecutor(@Qualifier("marketNewsExecutor") Executor refreshExecutor) {
        this.refreshExecutor = refreshExecutor;
    }

    @Autowired(required = false)
    void setMeterRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Autowired
    public MarketNewsService(
            LongHuBangService longHuBangService,
            StockRankService stockRankService,
            HotTrendService hotTrendService,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService,
            RedisProviderConcurrencyService concurrencyService,
            MarketSessionService marketSessionService,
            Clock clock) {
        this(
                longHuBangService,
                stockRankService,
                hotTrendService,
                redisTemplate,
                objectMapper,
                leaseService,
                tokenBucketService,
                concurrencyService,
                new com.stock.crawler.service.MarketNewsService(),
                marketSessionService,
                clock);
    }

    MarketNewsService(
            LongHuBangService longHuBangService,
            StockRankService stockRankService,
            HotTrendService hotTrendService,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService,
            RedisProviderConcurrencyService concurrencyService,
            com.stock.crawler.service.MarketNewsService delegate) {
        this(
                longHuBangService,
                stockRankService,
                hotTrendService,
                redisTemplate,
                objectMapper,
                leaseService,
                tokenBucketService,
                concurrencyService,
                delegate,
                new MarketSessionService(null, Clock.system(MARKET_ZONE)),
                Clock.system(MARKET_ZONE));
    }

    MarketNewsService(
            LongHuBangService longHuBangService,
            StockRankService stockRankService,
            HotTrendService hotTrendService,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService,
            RedisProviderConcurrencyService concurrencyService,
            com.stock.crawler.service.MarketNewsService delegate,
            MarketSessionService marketSessionService,
            Clock clock) {
        this.longHuBangService = longHuBangService;
        this.stockRankService = stockRankService;
        this.hotTrendService = hotTrendService;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.leaseService = leaseService;
        this.tokenBucketService = tokenBucketService;
        this.concurrencyService = concurrencyService;
        this.delegate = delegate;
        this.marketSessionService = marketSessionService;
        this.clock = clock;
    }

    MarketNewsService(
            LongHuBangService longHuBangService,
            StockRankService stockRankService,
            HotTrendService hotTrendService,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService,
            com.stock.crawler.service.MarketNewsService delegate) {
        this(
                longHuBangService,
                stockRankService,
                hotTrendService,
                redisTemplate,
                objectMapper,
                leaseService,
                tokenBucketService,
                null,
                delegate);
    }

    @Async("marketNewsExecutor")
    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        loadFromRedis();
        if (latest.get() == null) {
            refreshWithLease(false);
        }
    }

    @Scheduled(scheduler = "batchTaskScheduler",
            fixedDelay = 300_000L,
            initialDelayString = "#{T(java.util.concurrent.ThreadLocalRandom).current().nextLong(0, 30001)}")
    public void scheduleHotNewsRefresh() {
        try {
            refreshExecutor.execute(() -> refreshWithLease(true));
        } catch (RejectedExecutionException ex) {
            log.info("market_news_refresh_skipped reason=executor_busy");
        }
    }

    public void refreshHotNewsCache() {
        refreshWithLease(false);
    }

    private void refreshWithLease(boolean enforceFrequency) {
        Optional<RedisLeaseService.Lease> lease =
                leaseService.tryAcquire(REFRESH_LEASE_KEY, REFRESH_LEASE_TTL);
        if (lease.isEmpty()) {
            recordUpstream("all", "news_refresh", "lease_skipped", 0L);
            return;
        }
        try (RedisLeaseService.Lease _ = lease.orElseThrow()) {
            refreshSnapshot(enforceFrequency);
        }
    }

    private void refreshSnapshot(boolean enforceFrequency) {
        if (!refreshInProgress.compareAndSet(false, true)) {
            return;
        }
        try {
            Instant now = Instant.now(clock);
            if (enforceFrequency && !newsRefreshDue(now)) {
                return;
            }
            if (enforceFrequency) {
                lastNewsAttempt.set(now);
            }
            List<MarketNewsItem> refreshed = new ArrayList<>();
            for (MarketNewsSource source : MarketNewsSource.values()) {
                ProviderBudget budget = newsBudget(source);
                RedisProviderConcurrencyService.Permit permit = acquireConcurrency(
                        budget.provider(), Duration.ofSeconds(15));
                if (concurrencyService != null && permit == null) {
                    continue;
                }
                try (RedisProviderConcurrencyService.Permit _ = permit) {
                    if (!tokenBucketService.tryAcquire(
                            budget.provider(), budget.refillPeriod(), budget.burst())) {
                        log.debug("market_news_provider_budget_rejected provider={}", budget.provider());
                        continue;
                    }
                    long startedAt = System.nanoTime();
                    List<MarketNewsItem> sourceItems = delegate.fetchNews(source, MAX_LIMIT);
                    if (sourceItems != null && !sourceItems.isEmpty()) {
                        refreshed.addAll(sourceItems);
                        if (observations != null) observations.quality(source("news", budget.provider()),
                                new Quality(Instant.now(clock), null, Instant.now(clock), budget.provider(), "news",
                                        "loader", "UNKNOWN", "UNKNOWN", sourceItems.size(), false));
                        recordUpstream(
                                budget.provider(),
                                "news",
                                "success",
                                System.nanoTime() - startedAt);
                    } else {
                        recordUpstream(
                                budget.provider(),
                                "news",
                                "empty",
                                System.nanoTime() - startedAt);
                    }
                } catch (RuntimeException ex) {
                    recordUpstream(budget.provider(), "news", RuntimeObservations.failure(ex).name().toLowerCase(java.util.Locale.ROOT), 0L);
                    boolean providerCooldown =
                            tokenBucketService.suspendIfRateLimited(budget.provider(), ex);
                    if (providerCooldown) {
                        log.warn(
                                "market_news_provider_cooldown source={} provider={} message={}",
                                source,
                                budget.provider(),
                                ex.getMessage());
                    } else {
                        log.warn("market_news_source_refresh_failed source={} message={}",
                                source, ex.getMessage(), ex);
                    }
                }
            }
            MarketNewsSnapshot current = latest.get();
            if (refreshed.isEmpty()) {
                log.warn("market_news_refresh_kept_snapshot reason=no_source_succeeded");
                return;
            }
            List<MarketNewsItem> retained = retainLastSuccessBySource(
                    current == null ? List.of() : current.items(), refreshed);
            List<MarketHotBoard> refreshedBoards = new ArrayList<>(buildNewsBoards(retained));
            addAdditionalBoard(
                    refreshedBoards,
                    "longhubang",
                    Duration.ofMinutes(30),
                    Duration.ofHours(2),
                    "eastmoney",
                    Duration.ofSeconds(2),
                    1,
                    () -> buildLongHuBangBoard(MAX_LIMIT));
            addStockRankBoard(refreshedBoards);
            addAdditionalBoard(
                    refreshedBoards,
                    "baidu_hot",
                    Duration.ofMinutes(10),
                    Duration.ofMinutes(10),
                    "baidu",
                    Duration.ofSeconds(5),
                    1,
                    () -> buildHotTrendBoard("baidu", "百度热搜", MAX_LIMIT));
            addAdditionalBoard(
                    refreshedBoards,
                    "weibo_hot",
                    Duration.ofMinutes(10),
                    Duration.ofMinutes(10),
                    "weibo",
                    Duration.ofSeconds(5),
                    1,
                    () -> buildHotTrendBoard("weibo", "微博热搜", MAX_LIMIT));
            List<MarketHotBoard> retainedBoards = retainLastSuccessfulBoards(
                    current == null ? List.of() : current.boards(), refreshedBoards);
            if (retained.isEmpty() && retainedBoards.isEmpty()) {
                return;
            }
            MarketNewsSnapshot snapshot =
                    new MarketNewsSnapshot(Instant.now(clock), retained, retainedBoards);
            latest.set(snapshot);
            writeRedis(snapshot);
        } catch (RuntimeException ex) {
            log.warn("market_news_scheduled_refresh_failed message={}", ex.getMessage(), ex);
        } finally {
            refreshInProgress.set(false);
        }
    }

    private ProviderBudget newsBudget(MarketNewsSource source) {
        return switch (source) {
            case EASTMONEY_724 -> ProviderBudget.forSource("eastmoney");
            case CLS -> ProviderBudget.forSource("cls");
            case BAIDU_EXPRESS -> ProviderBudget.forSource("baidu");
        };
    }

    private void recordUpstream(
            String provider, String operation, String outcome, long elapsedNanos) {
        if (observations != null && "news".equals(operation)) {
            observations.record(source("news", provider), outcome(outcome), elapsedNanos > 0 ? elapsedNanos / 1_000_000 : -1);
            observations.record(Signal.NEWS, outcome(outcome), elapsedNanos > 0 ? elapsedNanos / 1_000_000 : -1);
        }
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.counter(
                "agentinvest.market.upstream.calls",
                "provider", provider,
                "operation", operation,
                "outcome", outcome).increment();
        if (elapsedNanos > 0L) {
            Timer.builder("agentinvest.market.upstream.duration")
                    .tag("provider", provider)
                    .tag("operation", operation)
                    .register(meterRegistry)
                    .record(Duration.ofNanos(elapsedNanos));
        }
    }

    private void addAdditionalBoard(
            List<MarketHotBoard> boards,
            String boardKey,
            Duration tradingInterval,
            Duration offHoursInterval,
            String provider,
            Duration refillPeriod,
            int burst,
            CheckedSupplier<MarketHotBoard> supplier) {
        if (!boardRefreshDue(boardKey, tradingInterval, offHoursInterval)) {
            return;
        }
        if (!acquireBackgroundBudget(provider, refillPeriod, burst, Duration.ofSeconds(12))) {
            return;
        }
        RedisProviderConcurrencyService.Permit permit =
                acquireConcurrency(provider, Duration.ofSeconds(20));
        if (concurrencyService != null && permit == null) {
            return;
        }
        try (RedisProviderConcurrencyService.Permit _ = permit) {
            MarketHotBoard board = supplier.get();
            if (hasItems(board)) {
                boards.add(board);
                lastBoardRefresh.put(boardKey, Instant.now(clock));
            }
        } catch (Exception ex) {
            tokenBucketService.suspendIfRateLimited(provider, ex);
            log.warn("market_hot_board_refresh_failed provider={} message={}",
                    provider, ex.getMessage(), ex);
        }
    }

    private void addStockRankBoard(List<MarketHotBoard> boards) {
        if (!boardRefreshDue(
                "stockrank", Duration.ofMinutes(5), Duration.ofMinutes(30))) {
            return;
        }
        if (!acquireBackgroundBudget(
                "eastmoney", Duration.ofSeconds(2), 1, Duration.ofSeconds(12))
                || !acquireBackgroundBudget(
                        "tencent", Duration.ofMillis(500), 2, Duration.ofSeconds(3))) {
            return;
        }
        RedisProviderConcurrencyService.Permit eastMoneyPermit =
                acquireConcurrency("eastmoney", Duration.ofSeconds(40));
        if (concurrencyService != null && eastMoneyPermit == null) {
            return;
        }
        try (RedisProviderConcurrencyService.Permit _ = eastMoneyPermit) {
            RedisProviderConcurrencyService.Permit tencentPermit =
                    acquireConcurrency("tencent", Duration.ofSeconds(40));
            if (concurrencyService != null && tencentPermit == null) {
                return;
            }
            try (RedisProviderConcurrencyService.Permit _ = tencentPermit) {
                MarketHotBoard board = buildStockRankBoard(MAX_LIMIT);
                if (hasItems(board)) {
                    boards.add(board);
                    lastBoardRefresh.put("stockrank", Instant.now(clock));
                }
            } catch (Exception ex) {
                tokenBucketService.suspendIfRateLimited("eastmoney", ex);
                tokenBucketService.suspendIfRateLimited("tencent", ex);
                log.warn("market_hot_board_refresh_failed provider=stockrank message={}",
                        ex.getMessage(), ex);
            }
        }
    }

    private RedisProviderConcurrencyService.Permit acquireConcurrency(
            String provider, Duration ttl) {
        if (concurrencyService == null) {
            return null;
        }
        return concurrencyService.tryAcquire(
                        provider, "tencent".equals(provider) ? 2 : 1, ttl)
                .orElse(null);
    }

    private boolean newsRefreshDue(Instant now) {
        LocalTime time = now.atZone(MARKET_ZONE).toLocalTime();
        Duration interval = !time.isBefore(LocalTime.of(7, 0))
                        && time.isBefore(LocalTime.of(23, 0))
                ? Duration.ofMinutes(5)
                : Duration.ofMinutes(15);
        Instant previous = lastNewsAttempt.get();
        return previous == null || !now.isBefore(previous.plus(interval));
    }

    private boolean boardRefreshDue(
            String boardKey, Duration tradingInterval, Duration offHoursInterval) {
        Instant now = Instant.now(clock);
        Duration interval = isTradingSession(now) ? tradingInterval : offHoursInterval;
        Instant previous = lastBoardRefresh.get(boardKey);
        return previous == null || !now.isBefore(previous.plus(interval));
    }

    private boolean isTradingSession(Instant instant) {
        return marketSessionService.isTradingSession(instant);
    }

    private boolean acquireBackgroundBudget(
            String provider, Duration refillPeriod, int burst, Duration maxWait) {
        long deadline = System.nanoTime() + maxWait.toNanos();
        do {
            if (tokenBucketService.tryAcquire(provider, refillPeriod, burst)) {
                return true;
            }
            try {
                TimeUnit.MILLISECONDS.sleep(100);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        } while (System.nanoTime() < deadline);
        return false;
    }

    private List<MarketHotBoard> buildNewsBoards(List<MarketNewsItem> news) {
        List<MarketHotBoard> boards = new ArrayList<>();
        groupBySource(news).forEach((source, items) -> {
            List<MarketHotItem> hotItems = new ArrayList<>();
            for (int index = 0; index < items.size(); index++) {
                MarketNewsItem item = items.get(index);
                hotItems.add(MarketHotItem.builder()
                        .rank(index + 1)
                        .title(item.getTitle())
                        .subtitle(item.getContent())
                        .time(item.getTime())
                        .url(item.getUrl())
                        .build());
            }
            boards.add(MarketHotBoard.builder()
                    .boardId("news-" + Integer.toHexString(source.hashCode()))
                    .boardName(source)
                    .source(source)
                    .updateTime(LocalDateTime.now().toString())
                    .items(hotItems)
                    .build());
        });
        return boards;
    }

    private List<MarketHotBoard> retainLastSuccessfulBoards(
            List<MarketHotBoard> previous, List<MarketHotBoard> refreshed) {
        Map<String, MarketHotBoard> retained = new LinkedHashMap<>();
        if (previous != null) {
            previous.stream().filter(this::hasItems)
                    .forEach(board -> retained.put(board.getBoardId(), board));
        }
        if (refreshed != null) {
            refreshed.stream().filter(this::hasItems)
                    .forEach(board -> retained.put(board.getBoardId(), board));
        }
        return List.copyOf(retained.values());
    }

    private boolean hasItems(MarketHotBoard board) {
        return board != null && board.getBoardId() != null
                && board.getItems() != null && !board.getItems().isEmpty();
    }

    /**
     * 获取热点新闻列表
     */
    public List<MarketNewsItem> listHotNews(String keyword, Integer limit) {
        MarketNewsSnapshot snapshot = latest.get();
        if (snapshot == null) {
            return List.of();
        }
        String normalizedKeyword = keyword == null ? "" : keyword.trim();
        int safeLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        return snapshot.items().stream()
                .filter(Objects::nonNull)
                .filter(item -> matchesKeyword(item, normalizedKeyword))
                .limit(safeLimit)
                .toList();
    }

    /**
     * 返回总览使用的只读新闻快照，并由数据层统一判断新鲜度。
     */
    public MarketNewsOverviewSnapshot getOverviewSnapshot(Integer limit) {
        MarketNewsSnapshot snapshot = latest.get();
        if (snapshot == null || snapshot.asOf() == null) {
            return new MarketNewsOverviewSnapshot("UNAVAILABLE", null, List.of());
        }
        int safeLimit = limit == null || limit <= 0 ? 4 : Math.min(limit, MAX_LIMIT);
        Instant now = Instant.now(clock);
        if (!now.isBefore(snapshot.asOf().plus(Duration.ofHours(24)))) {
            return new MarketNewsOverviewSnapshot("UNAVAILABLE", snapshot.asOf(), List.of());
        }
        String status = now.isBefore(snapshot.asOf().plus(Duration.ofMinutes(6)))
                ? "READY" : "STALE";
        return new MarketNewsOverviewSnapshot(
                status,
                snapshot.asOf(),
                snapshot.items().stream().limit(safeLimit).toList());
    }

    private boolean matchesKeyword(MarketNewsItem item, String keyword) {
        if (keyword.isEmpty()) {
            return true;
        }
        String title = item.getTitle() == null ? "" : item.getTitle();
        String content = item.getContent() == null ? "" : item.getContent();
        return title.contains(keyword) || content.contains(keyword);
    }

    private List<MarketNewsItem> retainLastSuccessBySource(
            List<MarketNewsItem> previous, List<MarketNewsItem> refreshed) {
        if (refreshed == null || refreshed.isEmpty()) {
            return previous;
        }
        Map<String, List<MarketNewsItem>> previousBySource = groupBySource(previous);
        Map<String, List<MarketNewsItem>> refreshedBySource = groupBySource(refreshed);
        previousBySource.forEach(refreshedBySource::putIfAbsent);
        Map<String, MarketNewsItem> deduplicated = new LinkedHashMap<>();
        refreshedBySource.values().stream()
                .flatMap(List::stream)
                .forEach(item -> deduplicated.putIfAbsent(newsKey(item), item));
        return List.copyOf(deduplicated.values());
    }

    private Map<String, List<MarketNewsItem>> groupBySource(List<MarketNewsItem> items) {
        Map<String, List<MarketNewsItem>> grouped = new LinkedHashMap<>();
        if (items == null) {
            return grouped;
        }
        for (MarketNewsItem item : items) {
            if (item == null) {
                continue;
            }
            String source = item.getSource() == null || item.getSource().isBlank()
                    ? "unknown" : item.getSource();
            grouped.computeIfAbsent(source, _ -> new ArrayList<>()).add(item);
        }
        return grouped;
    }

    private String newsKey(MarketNewsItem item) {
        return Objects.toString(item.getTitle(), "") + '#' + Objects.toString(item.getTime(), "");
    }

    private void loadFromRedis() {
        try {
            Object cached = redisTemplate.opsForValue().get(CACHE_KEY);
            if (cached == null) {
                return;
            }
            MarketNewsSnapshot snapshot = cached instanceof MarketNewsSnapshot typed
                    ? typed : objectMapper.convertValue(cached, MarketNewsSnapshot.class);
            if (snapshot.asOf() != null && !snapshot.items().isEmpty()) {
                latest.compareAndSet(null, snapshot);
            }
        } catch (RuntimeException ex) {
            log.warn("market_news_snapshot_read_failed message={}", ex.getMessage(), ex);
        }
    }

    private void writeRedis(MarketNewsSnapshot snapshot) {
        try {
            redisTemplate.opsForValue().set(CACHE_KEY, snapshot, SNAPSHOT_TTL);
        } catch (RuntimeException ex) {
            log.warn("market_news_snapshot_write_failed message={}", ex.getMessage(), ex);
        }
    }

    public record MarketNewsSnapshot(
            Instant asOf, List<MarketNewsItem> items, List<MarketHotBoard> boards) {

        public MarketNewsSnapshot {
            items = MarketNewsSnapshotCopies.news(items);
            boards = MarketNewsSnapshotCopies.boards(boards);
        }

        @Override
        public List<MarketNewsItem> items() {
            return MarketNewsSnapshotCopies.news(items);
        }

        @Override
        public List<MarketHotBoard> boards() {
            return MarketNewsSnapshotCopies.boards(boards);
        }
    }

    public record MarketNewsOverviewSnapshot(
            String status, Instant asOf, List<MarketNewsItem> items) {

        public MarketNewsOverviewSnapshot {
            items = MarketNewsSnapshotCopies.news(items);
        }

        @Override
        public List<MarketNewsItem> items() {
            return MarketNewsSnapshotCopies.news(items);
        }
    }


    /**
     * 获取热榜看板（多源）
     * 聚合：财联社、百度股市通（delegate）、龙虎榜、个股人气榜、百度热搜、微博热搜
     */
    public List<MarketHotBoard> listHotBoards(Integer limit) {
        MarketNewsSnapshot snapshot = latest.get();
        if (snapshot == null) {
            return List.of();
        }
        int itemLimit = limit == null || limit <= 0 ? 12 : Math.min(limit, MAX_LIMIT);
        return snapshot.boards().stream()
                .map(board -> MarketHotBoard.builder()
                        .boardId(board.getBoardId())
                        .boardName(board.getBoardName())
                        .source(board.getSource())
                        .updateTime(board.getUpdateTime())
                        .items(board.getItems().stream().limit(itemLimit).toList())
                        .build())
                .toList();
    }

    // ==================== 龙虎榜 ====================

    private MarketHotBoard buildLongHuBangBoard(int limit) throws IOException {
        LongHuBangService.LongHuBangResult result = longHuBangService.getLongHuBangList();
        List<MarketHotItem> items = new ArrayList<>();
        List<LongHuBangItem> source = result.getItems();
        if (source == null) {
            source = List.of();
        }
        int count = Math.min(source.size(), limit);
        for (int i = 0; i < count; i++) {
            LongHuBangItem item = source.get(i);
            items.add(MarketHotItem.builder()
                    .rank(i + 1)
                    .title(item.getName() + " " + item.getCode())
                    .subtitle(item.getReason() != null ? item.getReason() : "")
                    .time(item.getTradeDate())
                    .heat(formatAmount(item.getNetBuyAmt()))
                    .url("https://quote.eastmoney.com/" + item.getCode() + ".html")
                    .build());
        }
        return MarketHotBoard.builder()
                .boardId("longhubang")
                .boardName("龙虎榜")
                .source("东方财富")
                .updateTime(LocalDateTime.now().toString())
                .items(items)
                .build();
    }

    // ==================== 个股人气榜 ====================

    private MarketHotBoard buildStockRankBoard(int limit) throws IOException {
        List<StockRankItem> rankItems = stockRankService.getTopN(limit);
        List<MarketHotItem> items = new ArrayList<>();
        for (StockRankItem item : rankItems) {
            String priceStr = item.getClosePrice() != null
                    ? String.format("%.2f", item.getClosePrice()) : "--";
            String changeStr = formatChangePercent(item.getChangePercent());
            items.add(MarketHotItem.builder()
                    .rank(item.getRank())
                    .title(formatStockRankTitle(item))
                    .subtitle(priceStr + " " + changeStr)
                    .time(item.getRankChangeDesc())
                    .heat(String.valueOf(item.getRank()))
                    .url("https://quote.eastmoney.com/" + item.getMarket() + item.getPureCode() + ".html")
                    .build());
        }
        return MarketHotBoard.builder()
                .boardId("stockrank")
                .boardName("个股人气榜")
                .source("东方财富")
                .updateTime(LocalDateTime.now().toString())
                .items(items)
                .build();
    }

    // ==================== 百度热搜 / 微博热搜 ====================

    private MarketHotBoard buildHotTrendBoard(String platform, String boardName, int limit) {
        HotTrendResult trendResult = hotTrendService.getHotTrend(platform);
        List<MarketHotItem> items = new ArrayList<>();
        if (trendResult.getItems() != null) {
            int count = Math.min(trendResult.getItems().size(), limit);
            for (int i = 0; i < count; i++) {
                HotItem hotItem = trendResult.getItems().get(i);
                items.add(MarketHotItem.builder()
                        .rank(hotItem.getRank() != null ? hotItem.getRank() : i + 1)
                        .title(hotItem.getTitle())
                        .subtitle(hotItem.getExtra() != null ? hotItem.getExtra() : "")
                        .time(null)
                        .heat(hotItem.getHotScore() != null ? String.valueOf(hotItem.getHotScore()) : null)
                        .url(hotItem.getUrl())
                        .build());
            }
        }
        String updateTime = trendResult.getUpdatedAt() != null
                ? trendResult.getUpdatedAt().toString() : LocalDateTime.now().toString();
        return MarketHotBoard.builder()
                .boardId(platform + "hot")
                .boardName(boardName)
                .source(boardName)
                .updateTime(updateTime)
                .items(items)
                .build();
    }

    // ==================== 工具方法 ====================

    private String formatAmount(Double amount) {
        if (amount == null || amount == 0) {
            return "--";
        }
        if (Math.abs(amount) >= 100_000_000) {
            return String.format("%,.2f亿", amount / 100_000_000);
        }
        if (Math.abs(amount) >= 10_000) {
            return String.format("%,.2f万", amount / 10_000);
        }
        return String.format("%,.0f", amount);
    }

    private String formatChangePercent(Double percent) {
        if (percent == null) {
            return "--";
        }
        String sign = percent >= 0 ? "+" : "";
        return sign + String.format("%.2f%%", percent);
    }

    private String formatStockRankTitle(StockRankItem item) {
        String code = firstNonBlank(item.getPureCode(), item.getStockCode(), "--");
        String name = firstNonBlank(item.getStockName(), code);
        return name.equals(code) ? code : name + " " + code;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get() throws Exception;
    }
}
