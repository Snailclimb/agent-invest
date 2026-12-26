package com.agentinvest.market.sentiment;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.MarketBreadthSnapshot;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MarketSentimentCacheServiceTest {

    @Mock
    private MarketDataService marketDataService;
    @Mock
    private RedisTemplate<String, Object> redisTemplate;
    @Mock
    private ValueOperations<String, Object> valueOperations;

    private MarketSentimentCacheService service;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        MarketSentimentProperties properties = new MarketSentimentProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-07-10T02:40:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketSentimentCacheService(
                marketDataService,
                redisTemplate,
                new ObjectMapper(),
                new SimpleMeterRegistry(),
                properties,
                clock,
                new MarketSentimentCalculator(properties, ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void refreshCalculatesAndCachesTheLatestMarketSnapshot() {
        when(marketDataService.getMarketBreadth())
                .thenReturn(DataResult.success(
                        breadth(), "market-breadth:eastmoney-distribution", 3));

        service.refreshNow();

        MarketSentimentSnapshot snapshot = service.getLatest();
        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.READY);
        assertThat(snapshot.score()).isEqualTo(70);
        assertThat(snapshot.source()).isEqualTo("market-breadth:eastmoney-distribution");
        verify(valueOperations).set(
                eq("sentiment:market:latest:v2"),
                any(MarketSentimentSnapshot.class),
                eq(Duration.ofDays(30)));
    }

    @Test
    void failedRefreshRetainsTheLastScoreAsPartial() {
        when(marketDataService.getMarketBreadth()).thenReturn(
                DataResult.success(breadth(), "market-breadth:eastmoney-distribution", 3),
                DataResult.failure(
                        "market-breadth:eastmoney-distribution", "upstream unavailable", 3));

        service.refreshNow();
        service.refreshNow();

        MarketSentimentSnapshot snapshot = service.getLatest();
        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.PARTIAL);
        assertThat(snapshot.score()).isEqualTo(70);
        assertThat(snapshot.message()).isEqualTo("upstream unavailable");
    }

    @Test
    void failedInitialRefreshReturnsUnavailableInsteadOfNeutralScore() {
        when(marketDataService.getMarketBreadth())
                .thenReturn(DataResult.failure(
                        "market-breadth:eastmoney-distribution", "upstream unavailable", 3));

        service.refreshNow();

        MarketSentimentSnapshot snapshot = service.getLatest();
        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.UNAVAILABLE);
        assertThat(snapshot.score()).isNull();
    }

    @Test
    void marksAnAgedPartialSnapshotAsStale() {
        service = serviceAt("2026-07-10T02:51:00Z");
        when(marketDataService.getMarketBreadth()).thenReturn(
                DataResult.success(breadth(), "market-breadth:eastmoney-distribution", 3),
                DataResult.failure(
                        "market-breadth:eastmoney-distribution", "upstream unavailable", 3));

        service.refreshNow();
        service.refreshNow();

        MarketSentimentSnapshot snapshot = service.getLatest();
        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.STALE);
        assertThat(snapshot.score()).isEqualTo(70);
    }

    @Test
    void withdrawsAnExpiredLastKnownScoreAsUnavailable() {
        service = serviceAt("2026-07-10T03:01:00Z");
        when(marketDataService.getMarketBreadth()).thenReturn(
                DataResult.success(breadth(), "market-breadth:eastmoney-distribution", 3),
                DataResult.failure(
                        "market-breadth:eastmoney-distribution", "upstream unavailable", 3));

        service.refreshNow();
        service.refreshNow();

        MarketSentimentSnapshot snapshot = service.getLatest();
        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.UNAVAILABLE);
        assertThat(snapshot.score()).isNull();
    }

    @Test
    void retainsTheLatestScoreAsAClosingSnapshotAfterMarketClose() {
        service = serviceAt("2026-07-10T08:00:00Z");
        when(marketDataService.getMarketBreadth())
                .thenReturn(DataResult.success(
                        breadthAt("2026-07-10T07:05:00Z"),
                        "market-breadth:eastmoney-distribution",
                        3));

        service.refreshNow();

        MarketSentimentSnapshot snapshot = service.getLatest();
        assertThat(snapshot.status().name()).isEqualTo("CLOSED");
        assertThat(snapshot.score()).isEqualTo(70);
        assertThat(snapshot.components()).isNotNull();
    }

    @Test
    void retainsTheMostRecentClosingSnapshotOnAWeekend() {
        service = serviceAt("2026-07-11T04:00:00Z");
        when(marketDataService.getMarketBreadth())
                .thenReturn(DataResult.success(
                        breadthAt("2026-07-10T07:05:00Z"),
                        "market-breadth:eastmoney-distribution",
                        3));

        service.refreshNow();

        MarketSentimentSnapshot snapshot = service.getLatest();
        assertThat(snapshot.status().name()).isEqualTo("CLOSED");
        assertThat(snapshot.score()).isEqualTo(70);
    }

    @Test
    void initializesAClosingSnapshotAfterCloseWhenTheV2CacheIsEmpty() {
        service = serviceAtWithRefreshInfrastructure("2026-07-10T08:00:00Z");
        when(valueOperations.get("sentiment:market:latest:v2")).thenReturn(null);
        when(marketDataService.getMarketBreadth())
                .thenReturn(DataResult.success(
                        breadth(), "market-breadth:eastmoney-distribution", 3));

        service.initialize();

        verify(marketDataService).getMarketBreadth();
        assertThat(service.getLatest().status().name()).isEqualTo("CLOSED");
        assertThat(service.getLatest().score()).isEqualTo(70);
    }

    @Test
    void replacesAnIntradaySnapshotWhenStartingAfterMarketClose() {
        service = serviceAtWithRefreshInfrastructure("2026-07-10T08:00:00Z");
        MarketSentimentSnapshot intradaySnapshot = new MarketSentimentSnapshot(
                MarketSentimentStatus.READY,
                70,
                "偏暖",
                0.9D,
                Instant.parse("2026-07-10T02:40:00Z"),
                "market-breadth:eastmoney-distribution",
                null,
                null);
        when(valueOperations.get("sentiment:market:latest:v2")).thenReturn(intradaySnapshot);
        when(marketDataService.getMarketBreadth())
                .thenReturn(DataResult.success(
                        breadthAt("2026-07-10T07:05:00Z"),
                        "market-breadth:eastmoney-distribution",
                        3));

        service.initialize();

        verify(marketDataService).getMarketBreadth();
        assertThat(service.getLatest().asOf())
                .isEqualTo(Instant.parse("2026-07-10T07:05:00Z"));
    }

    @Test
    void coldStartReturnsUnavailableWithoutBlockingOnRedis() {
        MarketSentimentSnapshot snapshot = service.getLatest();

        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.UNAVAILABLE);
        verify(valueOperations, never()).get("sentiment:market:latest:v2");
    }

    @Test
    void scheduledRefreshSkipsUpstreamWhenAnotherInstanceOwnsTheLease() {
        RedisLeaseService leaseService = org.mockito.Mockito.mock(RedisLeaseService.class);
        when(leaseService.tryAcquire(eq("lease:market:sentiment:refresh"), eq(Duration.ofMinutes(4))))
                .thenReturn(Optional.empty());
        MarketSentimentProperties properties = new MarketSentimentProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-07-10T02:40:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketSentimentCacheService(
                marketDataService,
                redisTemplate,
                new ObjectMapper(),
                new SimpleMeterRegistry(),
                properties,
                clock,
                new MarketSentimentCalculator(properties, ZoneId.of("Asia/Shanghai")),
                leaseService,
                org.mockito.Mockito.mock(RedisTokenBucketService.class));

        service.refreshScheduled();

        verify(marketDataService, never()).getMarketBreadth();
    }

    @Test
    void scheduledRefreshSkipsUpstreamWhenEastMoneyBudgetIsUnavailable() {
        RedisLeaseService leaseService = org.mockito.Mockito.mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = org.mockito.Mockito.mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire(eq("lease:market:sentiment:refresh"), eq(Duration.ofMinutes(4))))
                .thenReturn(Optional.of(lease));
        RedisTokenBucketService tokenBucketService =
                org.mockito.Mockito.mock(RedisTokenBucketService.class);
        when(tokenBucketService.tryAcquire("eastmoney", Duration.ofSeconds(2), 1))
                .thenReturn(false);
        MarketSentimentProperties properties = new MarketSentimentProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-07-10T02:40:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketSentimentCacheService(
                marketDataService,
                redisTemplate,
                new ObjectMapper(),
                new SimpleMeterRegistry(),
                properties,
                clock,
                new MarketSentimentCalculator(properties, ZoneId.of("Asia/Shanghai")),
                leaseService,
                tokenBucketService);

        service.refreshScheduled();

        verify(marketDataService, never()).getMarketBreadth();
    }

    private MarketSentimentCacheService serviceAt(String instant) {
        MarketSentimentProperties properties = new MarketSentimentProperties();
        Clock clock = Clock.fixed(Instant.parse(instant), ZoneId.of("Asia/Shanghai"));
        return new MarketSentimentCacheService(
                marketDataService,
                redisTemplate,
                new ObjectMapper(),
                new SimpleMeterRegistry(),
                properties,
                clock,
                new MarketSentimentCalculator(properties, ZoneId.of("Asia/Shanghai")));
    }

    private MarketSentimentCacheService serviceAtWithRefreshInfrastructure(String instant) {
        MarketSentimentProperties properties = new MarketSentimentProperties();
        Clock clock = Clock.fixed(Instant.parse(instant), ZoneId.of("Asia/Shanghai"));
        RedisLeaseService leaseService = org.mockito.Mockito.mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = org.mockito.Mockito.mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire(eq("lease:market:sentiment:refresh"), eq(Duration.ofMinutes(4))))
                .thenReturn(Optional.of(lease));
        RedisTokenBucketService tokenBucketService =
                org.mockito.Mockito.mock(RedisTokenBucketService.class);
        when(tokenBucketService.tryAcquire("eastmoney", Duration.ofSeconds(2), 1))
                .thenReturn(true);
        return new MarketSentimentCacheService(
                marketDataService,
                redisTemplate,
                new ObjectMapper(),
                new SimpleMeterRegistry(),
                properties,
                clock,
                new MarketSentimentCalculator(properties, ZoneId.of("Asia/Shanghai")),
                leaseService,
                tokenBucketService,
                null,
                new com.agentinvest.market.calendar.MarketSessionService(null, clock));
    }

    private MarketBreadthSnapshot breadth() {
        return breadthAt("2026-07-10T02:40:00Z");
    }

    private MarketBreadthSnapshot breadthAt(String asOf) {
        return new MarketBreadthSnapshot(
                2,
                Instant.parse(asOf),
                1200,
                600,
                1200,
                50,
                100,
                20,
                100,
                20,
                null);
    }
}
