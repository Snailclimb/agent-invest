package com.agentinvest.market.sentiment;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.calendar.MarketSessionService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.MarketBreadthSnapshot;
import com.stock.crawler.model.MarketLimitPools;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static com.agentinvest.market.calendar.MarketSessionService.MARKET_ZONE;

@Slf4j
@Service
public class MarketLimitPoolCache {
    private static final String KEY = "sentiment:market:limit-pools:v1";
    private final MarketDataService market;
    private final MarketSessionService sessions;
    private final MarketSentimentProperties properties;
    private final RedisProviderConcurrencyService concurrency;
    private final RedisTokenBucketService budget;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Executor worker;
    private final Clock clock;
    private final MeterRegistry metrics;
    private volatile MarketLimitPools latest;

    public MarketLimitPoolCache(MarketDataService market, MarketSessionService sessions,
            MarketSentimentProperties properties, RedisProviderConcurrencyService concurrency,
            RedisTokenBucketService budget, StringRedisTemplate redis, ObjectMapper json,
            @Qualifier("marketLimitPoolExecutor") Executor worker, Clock clock, MeterRegistry metrics) {
        this.market = market;
        this.sessions = sessions;
        this.properties = properties;
        this.concurrency = concurrency;
        this.budget = budget;
        this.redis = redis;
        this.json = json;
        this.worker = worker;
        this.clock = clock;
        this.metrics = metrics;
    }

    // 比广度刷新提前一分钟。第二次只同步其他实例写入的结果，不重复请求东财。
    @Scheduled(cron = "0,30 4/10 9-15 * * MON-FRI", zone = "Asia/Shanghai", scheduler = "marketSentimentTaskScheduler")
    public void scheduled() {
        if (!properties.isEnabled() || !properties.isLimitPoolsEnabled()) return;
        var trigger = clock.instant().atZone(MARKET_ZONE);
        try {
            worker.execute(() -> {
                try {
                    if (!sessions.isTradingSession(trigger.toLocalDateTime())) return;
                    if (trigger.getSecond() >= 30) {
                        MarketLimitPools shared = readShared();
                        if (shared != null && (latest == null || shared.sampledAt().isAfter(latest.sampledAt()))) {
                            latest = shared;
                        }
                    } else {
                        refresh(trigger.toInstant());
                    }
                } catch (RuntimeException ex) {
                    record("failure");
                    log.warn("market_limit_pool_refresh_failed type={}", ex.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException ex) {
            record("busy");
        }
    }

    private void refresh(Instant trigger) {
        var slot = concurrency.tryAcquire("eastmoney", 1, Duration.ofSeconds(20));
        if (slot.isEmpty()) {
            record("busy");
            return;
        }
        var date = trigger.atZone(MARKET_ZONE).toLocalDate();
        MarketLimitPools pools;
        try (var ignored = slot.orElseThrow()) {
            if (!budget.tryAcquire("eastmoney", Duration.ofSeconds(2), 1)) {
                record("budget_skipped");
                return;
            }
            var result = market.getLimitPools(date);
            if (result == null || !result.isSuccess() || result.getData() == null || result.isStale()) {
                record("failure");
                return;
            }
            pools = result.getData();
            if (!date.equals(pools.tradeDate()) || pools.sampledAt().isBefore(trigger)
                    || pools.sampledAt().isAfter(clock.instant())) {
                record("invalid");
                return;
            }
        }
        latest = pools;
        record("success");
        try {
            redis.opsForValue().set(KEY, json.writeValueAsString(pools),
                    Duration.ofDays(properties.getClosedSnapshotRetentionDays()));
        } catch (JsonProcessingException | RuntimeException ex) {
            record("write_failure");
        }
    }

    private MarketLimitPools readShared() {
        try {
            String data = redis.opsForValue().get(KEY);
            return data == null ? null : json.readValue(data, MarketLimitPools.class);
        } catch (JsonProcessingException | RuntimeException ex) {
            record("read_failure");
            return null;
        }
    }

    // 热路径仅取一次内存快照，不查 Redis，不等待后台任务。
    MarketLimitPools select(MarketBreadthSnapshot breadth, Instant now) {
        var pools = latest;
        if (!properties.isLimitPoolsEnabled() || pools == null || breadth.getAsOf() == null) return null;
        var asOf = breadth.getAsOf().atZone(MARKET_ZONE);
        var sample = pools.sampledAt().atZone(MARKET_ZONE);
        if (!pools.tradeDate().equals(asOf.toLocalDate()) || !pools.tradeDate().equals(sample.toLocalDate())
                || !pools.tradeDate().equals(now.atZone(MARKET_ZONE).toLocalDate())
                || pools.sampledAt().isAfter(breadth.getAsOf()) || pools.sampledAt().isAfter(now)
                || !now.isBefore(pools.sampledAt().plus(Duration.ofMinutes(properties.getLimitPoolMaxAgeMinutes())))
                || (asOf.getHour() >= 15 && sample.toLocalTime().isBefore(LocalTime.of(15, 0)))
                || pools.up().size() + pools.down().size() > breadth.getActiveCount()) return null;
        return pools;
    }

    MarketLimitPools details(MarketLimitCounts counts) {
        var pools = latest;
        if (pools == null || !pools.sampledAt().equals(counts.sampledAt())) pools = readShared();
        return pools != null && pools.tradeDate().equals(counts.tradeDate())
                && pools.sampledAt().equals(counts.sampledAt()) ? pools : null;
    }

    private void record(String outcome) {
        metrics.counter("agentinvest.market.limit.pools.refresh", "outcome", outcome).increment();
    }
}
