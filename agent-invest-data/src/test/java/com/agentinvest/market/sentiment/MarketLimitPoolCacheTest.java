package com.agentinvest.market.sentiment;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.calendar.MarketSessionService;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.MarketBreadthSnapshot;
import com.stock.crawler.model.MarketLimitPools;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.agentinvest.market.calendar.MarketSessionService.MARKET_ZONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MarketLimitPoolCacheTest {
    private static final Instant AT = Instant.parse("2026-12-25T02:34:00Z");
    private static final LocalDate DATE = LocalDate.parse("2026-12-25");
    private final Clock clock = mock(Clock.class);
    private final MarketDataService market = mock(MarketDataService.class);
    private final RedisProviderConcurrencyService concurrency = mock(RedisProviderConcurrencyService.class);
    private final RedisTokenBucketService budget = mock(RedisTokenBucketService.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> strings = mock();
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final MarketSentimentProperties props = new MarketSentimentProperties();
    private final MarketSessionService sessions = new MarketSessionService(null, clock);
    private final MarketLimitPoolCache cache = new MarketLimitPoolCache(market, sessions, props, concurrency,
            budget, redis, mapper, Runnable::run, clock, metrics);
    private final MarketLimitPools pools = new MarketLimitPools(DATE, AT,
            List.of(new MarketLimitPools.Entry("sh600519", "样本", BigDecimal.TEN, 2)), List.of());

    @BeforeEach
    void prepare() {
        when(clock.instant()).thenReturn(AT);
        when(concurrency.tryAcquire(eq("eastmoney"), eq(1), any()))
                .thenReturn(Optional.of(mock(RedisProviderConcurrencyService.Permit.class)));
        when(budget.tryAcquire(eq("eastmoney"), any(), eq(1))).thenReturn(true);
        when(redis.opsForValue()).thenReturn(strings);
        when(market.getLimitPools(DATE)).thenReturn(DataResult.success(pools, "pool", 1));
    }

    private MarketBreadthSnapshot breadth(Instant time) {
        return new MarketBreadthSnapshot(2, time, 1200, 600, 1200, 50, 24, 65, 100, 90, null);
    }

    @SuppressWarnings("unchecked")
    private MarketSentimentCacheService service(MarketLimitPoolCache source) {
        RedisTemplate<String, Object> storage = mock(RedisTemplate.class);
        when(storage.opsForValue()).thenReturn(mock(ValueOperations.class));
        var result = new MarketSentimentCacheService(market, storage, mapper, metrics, props,
                clock, new MarketSentimentCalculator(props, MARKET_ZONE));
        result.setLimitPoolCache(source);
        when(market.getMarketBreadth()).thenReturn(DataResult.success(breadth(AT.plusSeconds(60)), "breadth", 5));
        return result;
    }

    @Test
    void finalRefreshAcceptsSchedulerJitterAndOnlyUsesClosingPools() {
        Instant sample = Instant.parse("2026-12-25T07:04:02Z");
        Instant refresh = Instant.parse("2026-12-25T07:05:00.125Z");
        when(clock.instant()).thenReturn(sample);
        var closing = new MarketLimitPools(DATE, sample, pools.up(), pools.down());
        when(market.getLimitPools(DATE)).thenReturn(DataResult.success(closing, "pool", 1));
        cache.scheduled();
        when(clock.instant()).thenReturn(refresh);
        var lease = mock(RedisLeaseService.class);
        when(lease.tryAcquire(anyString(), any())).thenReturn(Optional.of(mock(RedisLeaseService.Lease.class)));
        var service = new MarketSentimentCacheService(market, mock(org.mockito.Answers.RETURNS_DEEP_STUBS), mapper, metrics, props,
                clock, new MarketSentimentCalculator(props, MARKET_ZONE), lease, budget);
        service.setLimitPoolCache(cache);
        when(market.getMarketBreadth()).thenReturn(DataResult.success(breadth(refresh), "breadth", 1));
        service.refreshScheduled();
        when(clock.instant()).thenReturn(refresh.plusSeconds(60));
        service.refreshScheduled();
        verify(market).getMarketBreadth();
        assertThat(service.getLatest().status()).isEqualTo(MarketSentimentStatus.CLOSED);
        assertThat(service.getLimitPools()).isEqualTo(closing);
    }

    @Test
    void wrongDateAndBusyWorkerDoNotReplaceDistribution() {
        var wrong = new MarketLimitPools(DATE.minusDays(1), AT, pools.up(), pools.down());
        when(market.getLimitPools(DATE)).thenReturn(DataResult.success(wrong, "pool", 1));
        cache.scheduled();
        assertThat(cache.select(breadth(AT), AT)).isNull();
        var busy = new MarketLimitPoolCache(market, sessions, props, concurrency, budget, redis, mapper,
                task -> { throw new java.util.concurrent.RejectedExecutionException(); }, clock, metrics);
        busy.scheduled();
        assertThat(busy.select(breadth(AT), AT)).isNull();
        verify(market).getLimitPools(DATE);
        verifyNoInteractions(redis);
    }

    @Test
    void calculatesFromFreshPairAndPreservesDistributionAndMetadata() throws Exception {
        cache.scheduled();
        when(clock.instant()).thenReturn(AT.plusSeconds(60));
        var service = service(cache);
        service.refreshNow();
        var snapshot = service.getLatest();
        assertThat(snapshot.limits().estimated()).isFalse();
        assertThat(snapshot.limits().distributionDown()).isEqualTo(65);
        assertThat(snapshot.limits().down()).isZero();
        assertThat(snapshot.components().limit()).isEqualTo(1D / 6);
        assertThat(service.getLimitPools()).isEqualTo(pools);
        assertThat(metrics.get("agentinvest.market.sentiment.limit.difference").tag("side", "down")
                .summary().totalAmount()).isEqualTo(65);
        assertThat(mapper.readValue(mapper.writeValueAsString(snapshot), MarketSentimentSnapshot.class))
                .isEqualTo(snapshot);
        verify(market, times(1)).getLimitPools(DATE);
        verify(market, times(1)).getMarketBreadth();
        verify(strings, never()).get(anyString());
    }

    @Test
    void blockedPoolWorkerCannotBlockOrAddCallsToBreadthRefresh() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(market.getLimitPools(DATE)).thenAnswer(call -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return DataResult.success(pools, "pool", 1);
        });
        try (var worker = Executors.newSingleThreadExecutor(); var caller = Executors.newSingleThreadExecutor()) {
            var slow = new MarketLimitPoolCache(market, sessions, props, concurrency, budget, redis,
                    mapper, worker, clock, metrics);
            var service = service(slow);
            slow.scheduled();
            try {
                assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
                when(clock.instant()).thenReturn(AT.plusSeconds(60));
                caller.submit(service::refreshNow).get(1, TimeUnit.SECONDS);
                var snapshot = service.getLatest();
                assertThat(snapshot.limits().estimated()).isTrue();
                assertThat(snapshot.components().limit()).isEqualTo(-41D / 94);
                assertThat(service.getLimitPools()).isNull();
                verify(market, times(1)).getMarketBreadth();
                verifyNoInteractions(redis);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void rejectsFutureExpiredPreviousDayAndPreCloseSamples() {
        cache.scheduled();
        assertThat(cache.select(breadth(AT.minusSeconds(1)), AT)).isNull();
        assertThat(cache.select(breadth(AT), AT.plusSeconds(480))).isNull();
        assertThat(cache.select(breadth(AT.minusSeconds(86400)), AT)).isNull();
        var beforeClose = Instant.parse("2026-12-25T06:59:00Z");
        when(clock.instant()).thenReturn(beforeClose);
        when(market.getLimitPools(DATE)).thenReturn(DataResult.success(
                new MarketLimitPools(DATE, beforeClose, pools.up(), pools.down()), "pool", 1));
        cache.scheduled();
        assertThat(cache.select(breadth(beforeClose), beforeClose)).isNotNull();
        var close = beforeClose.plusSeconds(60);
        assertThat(cache.select(breadth(close), close)).isNull();
    }

    @Test
    void synchronizesSharedPairWithoutAnUpstreamCallAndSurvivesBrokenRedis() throws Exception {
        when(clock.instant()).thenReturn(AT.plusSeconds(30));
        when(strings.get(anyString())).thenReturn(mapper.writeValueAsString(pools), "{bad");
        cache.scheduled();
        cache.scheduled();
        assertThat(cache.select(breadth(AT.plusSeconds(60)), AT.plusSeconds(60))).isEqualTo(pools);
        verifyNoInteractions(market);
    }

    @Test
    void failuresOutsideSessionAndDisabledModeNeverPublishPools() {
        when(market.getLimitPools(DATE)).thenThrow(new IllegalStateException("test"));
        cache.scheduled();
        when(clock.instant()).thenReturn(AT.plusSeconds(86400));
        cache.scheduled();
        when(clock.instant()).thenReturn(AT);
        props.setLimitPoolsEnabled(false);
        cache.scheduled();
        verify(market, times(1)).getLimitPools(DATE);
        assertThat(cache.select(breadth(AT), AT)).isNull();
        verifyNoInteractions(redis);
    }
}
