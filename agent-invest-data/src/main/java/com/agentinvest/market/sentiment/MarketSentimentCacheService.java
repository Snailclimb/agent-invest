package com.agentinvest.market.sentiment;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.calendar.MarketSessionService;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.MarketBreadthSnapshot;
import com.stock.crawler.model.MarketLimitPools;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 市场情绪最新快照的计算、Redis 缓存和降级处理。
 */
@Slf4j
@Service
public class MarketSentimentCacheService {

    static final String CACHE_KEY = "sentiment:market:latest:v2";
    static final String REFRESH_LEASE_KEY = "lease:market:sentiment:refresh";
    private static final String MARKET_ZONE = "Asia/Shanghai";
    private static final String CLOSED_MESSAGE =
            "market is closed; showing the latest closing snapshot";
    private static final LocalTime MARKET_CLOSE_TIME = LocalTime.of(15, 0);
    private static final LocalTime SAMPLING_END_TIME = LocalTime.of(15, 5);
    private static final Duration REFRESH_LEASE_TTL = Duration.ofMinutes(4);

    private final MarketDataService marketDataService;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final MarketSentimentProperties properties;
    private final Clock clock;
    private final MarketSentimentCalculator calculator;
    private final RedisLeaseService leaseService;
    private final RedisTokenBucketService tokenBucketService;
    private final RedisProviderConcurrencyService concurrencyService;
    private final MarketSessionService marketSessionService;
    private final AtomicReference<MarketSentimentSnapshot> latest = new AtomicReference<>();
    private final AtomicBoolean refreshInProgress = new AtomicBoolean(false);
    private Executor refreshExecutor = Runnable::run;
    private MarketLimitPoolCache limitPoolCache;
    private volatile MarketLimitPools selectedPools;

    @Autowired
    void setLimitPoolCache(MarketLimitPoolCache limitPoolCache) {
        this.limitPoolCache = limitPoolCache;
    }

    /** 懒加载与当前评分匹配的名单，不允许读取操作触发上游刷新。 */
    public MarketLimitPools getLimitPools() {
        MarketLimitCounts counts = getLatest().limits();
        if (counts == null || counts.estimated() || limitPoolCache == null || !properties.isLimitPoolsEnabled()) {
            return null;
        }
        var pools = selectedPools;
        if (pools != null && pools.sampledAt().equals(counts.sampledAt())) return pools;
        return limitPoolCache.details(counts);
    }

    @Autowired
    void setRefreshExecutor(@Qualifier("marketSentimentExecutor") Executor refreshExecutor) {
        this.refreshExecutor = refreshExecutor;
    }

    @Autowired
    public MarketSentimentCacheService(
            MarketDataService marketDataService,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            MarketSentimentProperties properties,
            Clock clock,
            MarketSentimentCalculator calculator,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService,
            RedisProviderConcurrencyService concurrencyService,
            MarketSessionService marketSessionService) {
        this.marketDataService = marketDataService;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.properties = properties;
        this.clock = clock;
        this.calculator = calculator;
        this.leaseService = leaseService;
        this.tokenBucketService = tokenBucketService;
        this.concurrencyService = concurrencyService;
        this.marketSessionService = marketSessionService;
    }

    MarketSentimentCacheService(
            MarketDataService marketDataService,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            MarketSentimentProperties properties,
            Clock clock,
            MarketSentimentCalculator calculator) {
        this(
                marketDataService,
                redisTemplate,
                objectMapper,
                meterRegistry,
                properties,
                clock,
                calculator,
                null,
                null,
                null,
                new MarketSessionService(null, clock));
    }

    MarketSentimentCacheService(
            MarketDataService marketDataService,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            MarketSentimentProperties properties,
            Clock clock,
            MarketSentimentCalculator calculator,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService) {
        this(
                marketDataService,
                redisTemplate,
                objectMapper,
                meterRegistry,
                properties,
                clock,
                calculator,
                leaseService,
                tokenBucketService,
                null,
                new MarketSessionService(null, clock));
    }

    @Async("marketSentimentExecutor")
    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        if (!properties.isEnabled()) {
            return;
        }
        loadFromRedis();
        MarketSentimentSnapshot cached = latest.get();
        Instant now = Instant.now(clock);
        if (shouldBootstrapRefresh(cached, now)) {
            refreshWithLease();
        }
    }

    @Scheduled(
            cron = "${app.market-sentiment.refresh-cron:0 */5 9-15 * * MON-FRI}",
            zone = MARKET_ZONE,
            scheduler = "marketSentimentTaskScheduler")
    public void refreshScheduled() {
        try {
            refreshExecutor.execute(() -> {
                if (properties.isEnabled() && isSamplingTime(Instant.now(clock))) {
                    refreshWithLease();
                }
            });
        } catch (RejectedExecutionException ex) {
            recordRefresh("executor_busy");
        }
    }

    private void refreshWithLease() {
        var lease = leaseService.tryAcquire(REFRESH_LEASE_KEY, REFRESH_LEASE_TTL);
        if (lease.isEmpty()) {
            recordRefresh("lease_skipped");
            return;
        }
        try (RedisLeaseService.Lease _ = lease.orElseThrow()) {
            RedisProviderConcurrencyService.Permit permit = null;
            if (concurrencyService != null) {
                var acquired = concurrencyService.tryAcquire(
                        "eastmoney", 1, Duration.ofSeconds(30));
                if (acquired.isEmpty()) {
                    recordRefresh("concurrency_skipped");
                    return;
                }
                permit = acquired.orElseThrow();
            }
            try (RedisProviderConcurrencyService.Permit _ = permit) {
                if (tokenBucketService != null
                        && !tokenBucketService.tryAcquire(
                                "eastmoney", Duration.ofSeconds(2), 1)) {
                    recordRefresh("budget_skipped");
                    return;
                }
                refreshNow();
            }
        }
    }

    /**
     * 立即刷新最新市场情绪快照，供调度器和测试复用。
     */
    public void refreshNow() {
        if (!properties.isEnabled()) {
            latest.set(MarketSentimentSnapshot.unavailable(Instant.now(clock), "market sentiment is disabled"));
            return;
        }
        if (!refreshInProgress.compareAndSet(false, true)) {
            recordRefresh("skipped");
            return;
        }
        try {
            refreshInternal();
        } finally {
            refreshInProgress.set(false);
        }
    }

    public MarketSentimentSnapshot getLatest() {
        MarketSentimentSnapshot snapshot = latest.get();
        if (snapshot == null) {
            return MarketSentimentSnapshot.unavailable(
                    Instant.now(clock), "no market sentiment snapshot is available");
        }
        return resolveAvailability(snapshot);
    }

    private void refreshInternal() {
        DataResult<MarketBreadthSnapshot> result;
        try {
            result = marketDataService.getMarketBreadth();
        } catch (RuntimeException ex) {
            if (tokenBucketService != null) {
                tokenBucketService.suspendIfRateLimited("eastmoney", ex);
            }
            publishFailure("market breadth request failed: " + ex.getMessage());
            recordRefresh("failure");
            log.warn("market_sentiment_refresh_failed reason=exception message={}", ex.getMessage(), ex);
            return;
        }
        if (result == null || !result.isSuccess() || result.getData() == null) {
            publishFailure(result == null ? "market breadth returned no result" : result.getMessage());
            recordRefresh("failure");
            log.warn("market_sentiment_refresh_failed source={} message={}",
                    result == null ? "unknown" : result.getSource(),
                    result == null ? "null_result" : result.getMessage());
            return;
        }

        var breadth = result.getData();
        Instant now = clock.instant();
        var pools = limitPoolCache == null ? null : limitPoolCache.select(breadth, now);
        MarketLimitCounts counts = pools == null ? MarketLimitCounts.estimate(breadth, now)
                : MarketLimitCounts.fromPools(breadth, pools);
        meterRegistry.counter("agentinvest.market.sentiment.limits", "source", counts.source()).increment();
        if (pools != null) {
            int upDelta = counts.up() - counts.distributionUp();
            int downDelta = counts.down() - counts.distributionDown();
            meterRegistry.summary("agentinvest.market.sentiment.limit.difference", "side", "up").record(Math.abs(upDelta));
            meterRegistry.summary("agentinvest.market.sentiment.limit.difference", "side", "down").record(Math.abs(downDelta));
            if (upDelta != 0 || downDelta != 0) {
                log.info("market_limit_difference date={} poolAt={} breadthAt={} poolUp={} poolDown={} distributionUp={} distributionDown={}",
                        counts.tradeDate(), counts.sampledAt(), breadth.getAsOf(), counts.up(), counts.down(),
                        counts.distributionUp(), counts.distributionDown());
            }
        }
        MarketSentimentSnapshot calculated = calculator.calculate(breadth, now, counts);
        MarketSentimentSnapshot snapshot = new MarketSentimentSnapshot(
                calculated.status(),
                calculated.score(),
                calculated.label(),
                calculated.confidence(),
                calculated.asOf(),
                safeSource(result.getSource()),
                null,
                calculated.components(), counts);
        selectedPools = pools;
        latest.set(snapshot);
        writeRedis(snapshot);
        recordRefresh("success");
    }

    private void publishFailure(String message) {
        MarketSentimentSnapshot current = latest.get();
        if (current == null || current.score() == null) {
            latest.set(MarketSentimentSnapshot.unavailable(Instant.now(clock), safeMessage(message)));
            return;
        }
        latest.set(current.withStatus(MarketSentimentStatus.PARTIAL, safeMessage(message)));
    }

    private void loadFromRedis() {
        try {
            Object cached = redisTemplate.opsForValue().get(CACHE_KEY);
            if (cached == null) {
                return;
            }
            MarketSentimentSnapshot snapshot = cached instanceof MarketSentimentSnapshot typed
                    ? typed
                    : objectMapper.convertValue(cached, MarketSentimentSnapshot.class);
            validateSnapshot(snapshot);
            latest.compareAndSet(null, snapshot);
            meterRegistry.counter("agentinvest.market.sentiment.cache", "outcome", "hit").increment();
        } catch (RuntimeException ex) {
            meterRegistry.counter("agentinvest.market.sentiment.cache", "outcome", "read_failure").increment();
            log.warn("market_sentiment_redis_read_failed message={}", ex.getMessage(), ex);
        }
    }

    private void writeRedis(MarketSentimentSnapshot snapshot) {
        try {
            redisTemplate.opsForValue().set(
                    CACHE_KEY, snapshot, Duration.ofDays(properties.getCacheTtlDays()));
            meterRegistry.counter("agentinvest.market.sentiment.cache", "outcome", "write_success").increment();
        } catch (RuntimeException ex) {
            meterRegistry.counter("agentinvest.market.sentiment.cache", "outcome", "write_failure").increment();
            log.warn("market_sentiment_redis_write_failed message={}", ex.getMessage(), ex);
        }
    }

    private boolean isSamplingTime(Instant instant) {
        if (!marketSessionService.isTradingDay(instant)) {
            return false;
        }
        LocalTime time = instant.atZone(MarketSessionService.MARKET_ZONE).toLocalTime();
        return !time.isBefore(LocalTime.of(9, 30)) && time.isBefore(SAMPLING_END_TIME.plusMinutes(1));
    }

    private boolean shouldBootstrapRefresh(MarketSentimentSnapshot snapshot, Instant now) {
        if (!isBootstrapRefreshTime(now)) {
            return false;
        }
        if (snapshot == null || snapshot.score() == null || snapshot.asOf() == null) {
            return true;
        }
        LocalDate currentDate = now.atZone(MarketSessionService.MARKET_ZONE).toLocalDate();
        LocalDate snapshotDate = snapshot.asOf()
                .atZone(MarketSessionService.MARKET_ZONE)
                .toLocalDate();
        if (!snapshotDate.equals(currentDate)
                || resolveAvailability(snapshot).status() == MarketSentimentStatus.UNAVAILABLE) {
            return true;
        }
        LocalTime currentTime = now.atZone(MarketSessionService.MARKET_ZONE).toLocalTime();
        LocalTime snapshotTime = snapshot.asOf()
                .atZone(MarketSessionService.MARKET_ZONE)
                .toLocalTime();
        return currentTime.isAfter(SAMPLING_END_TIME)
                && snapshotTime.isBefore(MARKET_CLOSE_TIME);
    }

    private boolean isBootstrapRefreshTime(Instant instant) {
        if (!marketSessionService.isTradingDay(instant)) {
            return false;
        }
        LocalTime time = instant.atZone(MarketSessionService.MARKET_ZONE).toLocalTime();
        return !time.isBefore(LocalTime.of(9, 30));
    }

    private MarketSentimentSnapshot resolveAvailability(MarketSentimentSnapshot snapshot) {
        if (snapshot.status() == MarketSentimentStatus.UNAVAILABLE) {
            return snapshot;
        }
        Instant asOf = snapshot.asOf();
        if (asOf == null) {
            return unavailableFrom(snapshot, "market sentiment snapshot has no timestamp");
        }
        Instant now = Instant.now(clock);
        if (!isSamplingTime(now)) {
            if (!now.isBefore(asOf.plus(
                    Duration.ofDays(properties.getClosedSnapshotRetentionDays())))) {
                return unavailableFrom(snapshot, "closing market sentiment snapshot expired");
            }
            return snapshot.withStatus(MarketSentimentStatus.CLOSED, CLOSED_MESSAGE);
        }
        if (!now.isBefore(asOf.plus(Duration.ofMinutes(properties.getUnavailableAfterMinutes())))) {
            return unavailableFrom(snapshot, "last known market sentiment snapshot expired");
        }
        if (!now.isBefore(asOf.plus(Duration.ofMinutes(properties.getStaleAfterMinutes())))) {
            return snapshot.withStatus(MarketSentimentStatus.STALE, "market sentiment snapshot is stale");
        }
        return snapshot;
    }

    private MarketSentimentSnapshot unavailableFrom(MarketSentimentSnapshot snapshot, String message) {
        return new MarketSentimentSnapshot(
                MarketSentimentStatus.UNAVAILABLE,
                null,
                null,
                0D,
                snapshot.asOf(),
                snapshot.source(),
                message,
                null);
    }

    private void validateSnapshot(MarketSentimentSnapshot snapshot) {
        if (snapshot == null || snapshot.status() == null || snapshot.asOf() == null) {
            throw new IllegalArgumentException("invalid market sentiment cache snapshot");
        }
        if (snapshot.status() != MarketSentimentStatus.UNAVAILABLE && snapshot.score() == null) {
            throw new IllegalArgumentException("available market sentiment cache snapshot has no score");
        }
    }

    private void recordRefresh(String outcome) {
        meterRegistry.counter("agentinvest.market.sentiment.refresh", "outcome", outcome).increment();
    }

    private String safeSource(String source) {
        return source == null || source.isBlank() ? "unknown" : source;
    }

    private String safeMessage(String message) {
        return message == null || message.isBlank() ? "market breadth is unavailable" : message;
    }
}
