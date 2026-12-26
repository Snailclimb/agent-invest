package com.agentinvest.market.kline;

import com.agentinvest.market.health.DataSourceHealthService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.exception.MarketDataAccessException;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.PriceAdjustment;
import com.stock.crawler.model.StockQuote;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("K 线服务可靠性测试")
class KLineServiceTest {

    private RedisTemplate<String, Object> redisTemplate;
    private ValueOperations<String, Object> valueOperations;
    private DataSourceHealthService healthService;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(RedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        healthService = mock(DataSourceHealthService.class);
        meterRegistry = new SimpleMeterRegistry();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    void localBudgetExhaustionDoesNotPenalizeProviderHealth() {
        var source = new SequenceDataSource("queued", 1, List.of()) {
            @Override public List<KLineData> getKLineData(String code, String period, int days) {
                throw new MarketDataAccessException(getName(), "kline", "local queue deadline",
                        new com.stock.crawler.exception.RequestBudgetExceededException("throttle queue"));
            }
        };
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        var service = new KLineService(List.of(source), redisTemplate, healthService, meterRegistry,
                null, null, Runnable::run, new KLineExecutionProperties());
        assertEquals("timeout", service.getKLineDataResult("sz300750", "day", 3).outcome());
        verify(healthService, never()).markKLineFailure(anyString(), anyString(), anyString());
    }

    @Test
    void strictQuerySkipsAdjustedSourceAndCannotReuseDisplayCache() {
        var adjusted = kline("2026-07-10", "10");
        adjusted.setAdjustment(PriceAdjustment.QFQ);
        var raw = kline("2026-07-10", "12");
        raw.setAdjustment(PriceAdjustment.UNADJUSTED);
        var east = new SequenceDataSource("EastMoney", 1, List.of(adjusted));
        var sina = new SequenceDataSource("Sina", 2, List.of(raw));
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(east, sina));
        var service = new KLineService(List.of(east, sina), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        var observations = new com.agentinvest.common.monitor.RuntimeObservations(meterRegistry, 15, 20);
        service.setObservations(observations);
        assertEquals(PriceAdjustment.QFQ, service.getKLineDataResult("sz300750", "day", 3).adjustment());
        var strict = service.getUnadjustedKLineDataResult("sz300750", "day", 3);
        assertEquals("Sina", strict.source());
        assertEquals(PriceAdjustment.UNADJUSTED, strict.adjustment());
        assertEquals(new BigDecimal("12"), strict.data().getFirst().getClose());
        assertEquals(2, east.callCount.get());
        assertEquals(1, sina.callCount.get());
        // Both in-memory entries remain independent on subsequent calls.
        assertEquals(PriceAdjustment.QFQ, service.getKLineDataResult("sz300750", "day", 3).adjustment());
        assertEquals(PriceAdjustment.UNADJUSTED, service.getUnadjustedKLineDataResult("sz300750", "day", 3).adjustment());
        assertEquals(2, east.callCount.get());
        assertEquals(1, sina.callCount.get());
        var load = observations.snapshot().stream().filter(item -> item.id().equals("KLINE_LOAD")).findFirst().orElseThrow();
        var query = observations.snapshot().stream().filter(item -> item.id().equals("KLINE")).findFirst().orElseThrow();
        assertEquals(2L, load.counts().get(com.agentinvest.common.monitor.RuntimeObservations.Outcome.SUCCESS));
        assertEquals(1L, load.fallbacks());
        assertEquals(4L, query.counts().get(com.agentinvest.common.monitor.RuntimeObservations.Outcome.SUCCESS));
        assertEquals("UNADJUSTED", query.quality().priceBasis());
    }

    @Test
    void strictQueryRejectsUnknownFreshAndStaleCacheInsteadOfSilentlyDowngrading() {
        var unknown = kline("2026-07-10", "10");
        var source = new SequenceDataSource("unknown", 1, List.of(unknown));
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        when(valueOperations.get(anyString())).thenReturn(cached(List.of(unknown)));
        var service = new KLineService(List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getUnadjustedKLineDataResult("sz300750", "day", 3);
        assertEquals("incompatible_basis", result.outcome());
        assertEquals("unknown", result.failureSource());
        assertTrue(result.data().isEmpty());
        assertTrue(result.retryableFailure());
        assertFalse(result.comparableToQuotedPrice());
    }

    @Test
    @DisplayName("Redis 空列表应视为未命中并重新抓取")
    void treatsEmptyRedisListAsCacheMiss() {
        SequenceDataSource source = new SequenceDataSource("daily", 1, List.of(kline("2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenReturn(List.of());
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "day", 3);

        assertFalse(result.isEmpty());
        assertEquals(1, source.callCount.get());
    }

    @Test
    @DisplayName("Caffeine 不应保留空结果五分钟")
    void invalidatesEmptyCaffeineResult() {
        SequenceDataSource source = new SequenceDataSource(
                "recovering",
                1,
                List.of(),
                List.of(kline("2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> first = service.getKLineData("sz300750", "day", 3);
        List<KLineData> second = service.getKLineData("sz300750", "day", 3);

        assertEquals(0, first.size());
        assertEquals(1, second.size());
        assertEquals(2, source.callCount.get());
    }

    @Test
    @DisplayName("年 K 应跳过不支持 K 线的数据源并从日 K 聚合")
    void aggregatesYearKlineFromCapableDailySource() {
        SequenceDataSource quoteOnly = new SequenceDataSource("quote-only", 0, List.of()) {
            @Override
            public boolean supportsKLinePeriod(String period) {
                return false;
            }
        };
        SequenceDataSource dailySource = new SequenceDataSource(
                "daily",
                2,
                List.of(
                        kline("2025-12-31", "10"),
                        kline("2026-01-02", "11"),
                        kline("2026-07-10", "12")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("year")).thenReturn(List.of(quoteOnly, dailySource));
        KLineService service = new KLineService(
                List.of(quoteOnly, dailySource), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "year", 50);

        assertEquals(1, result.size());
        assertEquals("year", result.getFirst().getPeriod());
        assertEquals(0, quoteOnly.callCount.get());
        assertEquals("day", dailySource.requestedPeriod);
        assertEquals(12_750, dailySource.requestedDays);
    }

    @Test
    @DisplayName("年 K 首选源超时时应无缝切换到其他日 K 来源")
    void aggregatesYearKlineFromFallbackSourceWhenPreferredTimesOut() {
        SequenceDataSource eastMoneyTimeout = new SequenceDataSource("EastMoney", 1, List.of()) {
            @Override
            public List<KLineData> getKLineData(String stockCode, String period, int days) {
                callCount.incrementAndGet();
                throw new MarketDataAccessException(
                        getName(),
                        "kline",
                        "EastMoney K-line request failed",
                        new SocketTimeoutException("Read timed out"));
            }
        };
        SequenceDataSource fallback = new SequenceDataSource(
                "BaiduKLine",
                2,
                List.of(
                        kline("sh600519", "2025-12-31", "10"),
                        kline("sh600519", "2026-01-02", "11"),
                        kline("sh600519", "2026-07-10", "12")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("year")).thenReturn(List.of(eastMoneyTimeout));
        KLineService service = new KLineService(
                List.of(eastMoneyTimeout, fallback), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sh600519", "year", 50);

        assertEquals(1, result.size());
        assertEquals("year", result.getFirst().getPeriod());
        assertEquals(1, eastMoneyTimeout.callCount.get());
        assertEquals(1, fallback.callCount.get());
        assertEquals("day", fallback.requestedPeriod);
        assertEquals(12_750, fallback.requestedDays);
        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.fetch")
                .tags("source", "EastMoney", "period", "year", "outcome", "timeout")
                .timer().count());
        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.result")
                .tags("period", "year", "result", "fresh")
                .counter().count());
    }

    @Test
    void respectsDailySourceLimitForLongMonthlyRequestAndDropsPartialFirstMonth() {
        SequenceDataSource source = new SequenceDataSource("Sina", 1, List.of(
                kline("2022-08-17", "10"), kline("2022-09-30", "12"))) {
            @Override public int maxDailyKLineBars() { return 1000; }
        };
        when(healthService.getAvailableKLineSources("month")).thenReturn(List.of(source));
        var service = new KLineService(List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getKLineData("sz300750", "month", 360);
        assertEquals(1000, source.requestedDays);
        assertEquals(1, source.callCount.get());
        assertEquals(1, result.size());
        assertEquals(LocalDate.of(2022, 9, 30), result.getFirst().getDate());
    }

    @Test
    @DisplayName("异常回退时每个源一次请求内最多调用一次")
    void callsEachFallbackSourceOnlyOnce() {
        SequenceDataSource failing = new SequenceDataSource("failing", 1, List.of()) {
            @Override
            public List<KLineData> getKLineData(String stockCode, String period, int days) {
                callCount.incrementAndGet();
                throw new MarketDataAccessException(
                        getName(), "kline", "simulated failure", new IllegalStateException("boom"));
            }
        };
        SequenceDataSource empty = new SequenceDataSource("empty", 2, List.of());
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(failing, empty));
        KLineService service = new KLineService(
                List.of(failing, empty), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        service.getKLineData("sz300750", "day", 3);

        assertEquals(1, failing.callCount.get());
        assertEquals(1, empty.callCount.get());
    }

    @Test
    @DisplayName("新鲜结果应记录来源抓取和最终结果指标")
    void recordsFreshFetchMetricsWithoutStockCodeTag() {
        SequenceDataSource source = new SequenceDataSource("daily", 1, List.of(kline("2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        service.getKLineData("sz300750", "day", 3);

        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.fetch")
                .tags("source", "daily", "period", "day", "outcome", "fresh")
                .timer().count());
        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.result")
                .tags("period", "day", "result", "fresh")
                .counter().count());
        for (Meter meter : meterRegistry.getMeters()) {
            assertNull(meter.getId().getTag("stock"));
            assertNull(meter.getId().getTag("stockCode"));
        }
    }

    @Test
    @DisplayName("全源为空时应返回七天 stale 并记录降级指标")
    void returnsAndRecordsStaleResult() {
        SequenceDataSource source = new SequenceDataSource("empty", 1, List.of());
        when(valueOperations.get(anyString())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return key.startsWith("market:kline:v6:stale:")
                    ? cached(List.of(kline("2026-07-09", "9")))
                    : null;
        });
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "day", 3);

        assertEquals(1, result.size());
        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.fetch")
                .tags("source", "empty", "period", "day", "outcome", "empty")
                .timer().count());
        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.result")
                .tags("period", "day", "result", "stale")
                .counter().count());
    }

    @Test
    @DisplayName("降级结果应保留 stale、来源和数据日期元信息")
    void returnsStaleMetadataForToolConsumers() {
        SequenceDataSource source = new SequenceDataSource("EastMoney", 1, List.of());
        when(valueOperations.get(anyString())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return key.startsWith("market:kline:v6:stale:")
                    ? cached(List.of(kline("2026-07-09", "9")))
                    : null;
        });
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        RedisTokenBucketService tokenBucketService = mock(RedisTokenBucketService.class);
        Instant retryAt = Instant.now().plusSeconds(60);
        when(tokenBucketService.acquire(anyString(), any(Duration.class), anyInt())).thenReturn(
                new RedisTokenBucketService.Admission(false, "upstream_cooldown", retryAt));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, tokenBucketService, null,
                Runnable::run, new KLineExecutionProperties());

        KLineQueryResult result = service.getKLineDataResult("sz300750", "day", 3);

        assertTrue(result.stale());
        assertEquals("Sina", result.source());
        assertEquals("EastMoney", result.failureSource());
        assertEquals("redis-stale", result.cacheTier());
        assertEquals("rate_limited", result.fallbackReason());
        assertEquals("upstream_cooldown", result.failureReason());
        assertEquals(retryAt, result.retryAt());
        assertEquals("stale", result.outcome());
        assertEquals(LocalDate.of(2026, 7, 9), result.asOf());
        assertEquals(1, result.data().size());
    }

    @Test
    @DisplayName("Redis 命中和最终空结果应分别计数")
    void recordsRedisAndEmptyResults() {
        SequenceDataSource empty = new SequenceDataSource("empty", 1, List.of());
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(empty));
        KLineService service = new KLineService(
                List.of(empty), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        when(valueOperations.get(anyString())).thenReturn(cached(List.of(kline("2026-07-10", "10"))));

        service.getKLineData("sz300750", "day", 3);

        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.result")
                .tags("period", "day", "result", "redis")
                .counter().count());

        when(valueOperations.get(anyString())).thenReturn(null);
        service.getKLineData("sz300750", "day", 4);

        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.result")
                .tags("period", "day", "result", "empty")
                .counter().count());
    }

    @Test
    @DisplayName("Redis Map 数据应转换为 KLineData")
    void convertsRedisMapPayload() {
        Map<String, Object> cached = new LinkedHashMap<>();
        cached.put("code", "sz300750");
        cached.put("date", "2026-07-10");
        cached.put("open", 10);
        cached.put("high", 11);
        cached.put("low", 9);
        cached.put("close", 10.5);
        cached.put("period", "day");
        when(valueOperations.get(anyString())).thenReturn(cached(List.of(cached)));
        KLineService service = new KLineService(
                List.of(), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "day", 3);

        assertEquals(1, result.size());
        assertEquals(LocalDate.of(2026, 7, 10), result.getFirst().getDate());
    }

    @Test
    @DisplayName("Redis 读取异常不应阻断数据源回源")
    void fallsBackWhenRedisOperationsFail() {
        SequenceDataSource source = new SequenceDataSource("daily", 1, List.of(kline("2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenThrow(new IllegalStateException("redis down"));
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "day", 3);

        assertEquals(1, result.size());
        assertEquals(1, source.callCount.get());
    }

    @Test
    @DisplayName("健康列表为空时应按优先级回退到原始日 K 来源")
    void fallsBackToOriginalSourcesWhenHealthListIsEmpty() {
        SequenceDataSource unavailable = new SequenceDataSource("unavailable", 1, List.of(kline("2026-07-09", "9"))) {
            @Override
            public boolean isAvailable() {
                return false;
            }
        };
        SequenceDataSource available = new SequenceDataSource("available", 2, List.of(kline("2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of());
        KLineService service = new KLineService(
                List.of(unavailable, available), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "day", 3);

        assertEquals(1, result.size());
        assertEquals(0, unavailable.callCount.get());
        assertEquals(1, available.callCount.get());
    }

    @Test
    @DisplayName("健康首选源无数据时应继续尝试其他日 K 来源")
    void fallsBackToOtherSourcesWhenHealthySourceReturnsEmpty() {
        SequenceDataSource preferredEmpty = new SequenceDataSource("preferred-empty", 1, List.of());
        SequenceDataSource fallback = new SequenceDataSource(
                "fallback", 2, List.of(kline("sh000001", "2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(preferredEmpty));
        KLineService service = new KLineService(
                List.of(preferredEmpty, fallback), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sh000001", "day", 3);

        assertEquals(1, result.size());
        assertEquals(1, preferredEmpty.callCount.get());
        assertEquals(1, fallback.callCount.get());
    }

    @Test
    @DisplayName("指数 K 线应使用独立缓存命名空间，避免复用历史错误个股缓存")
    void usesDedicatedCacheNamespaceForIndexKLine() {
        SequenceDataSource source = new SequenceDataSource("daily", 1, List.of(kline("sh000001", "2026-07-10", "3996")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        service.getKLineData("sh000001", "day", 3);

        verify(valueOperations).get("market:kline:index:v6:sh000001:day:3");
    }

    @Test
    @DisplayName("数据源超时应记录 timeout 抓取结果并继续回退")
    void recordsSourceTimeoutAndFallsBack() {
        SequenceDataSource timeout = new SequenceDataSource("timeout", 1, List.of()) {
            @Override
            public List<KLineData> getKLineData(String stockCode, String period, int days) {
                callCount.incrementAndGet();
                throw new MarketDataAccessException(
                        getName(), "kline", "timeout", new SocketTimeoutException("slow"));
            }
        };
        SequenceDataSource available = new SequenceDataSource("available", 2, List.of(kline("2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(timeout, available));
        KLineService service = new KLineService(
                List.of(timeout, available), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "day", 3);

        assertEquals(1, result.size());
        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.fetch")
                .tags("source", "timeout", "period", "day", "outcome", "timeout")
                .timer().count());
        verify(healthService).markKLineFailure("timeout", "day", "timeout");
    }

    @Test
    @DisplayName("全源超时且无 stale 时最终结果应标记 timeout")
    void recordsTimeoutResultWhenAllSourcesTimeOut() {
        SequenceDataSource timeout = new SequenceDataSource("timeout", 1, List.of()) {
            @Override
            public List<KLineData> getKLineData(String stockCode, String period, int days) {
                callCount.incrementAndGet();
                throw new MarketDataAccessException(
                        getName(), "kline", "timeout", new SocketTimeoutException("slow"));
            }
        };
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(timeout));
        KLineService service = new KLineService(
                List.of(timeout), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());

        List<KLineData> result = service.getKLineData("sz300750", "day", 3);

        assertTrue(result.isEmpty());
        assertEquals(1.0, meterRegistry.get("agentinvest.market.kline.result")
                .tags("period", "day", "result", "timeout")
                .counter().count());
        assertNull(meterRegistry.find("agentinvest.market.kline.result")
                .tags("period", "day", "result", "empty")
                .counter());
    }

    @Test
    @DisplayName("token bucket 拒绝时不应调用数据源（防 IP 封禁的核心）")
    void skipsDataSourceWhenTokenBucketRejects() {
        SequenceDataSource source = new SequenceDataSource("eastmoney", 1, List.of(kline("2026-07-10", "10")));
        when(valueOperations.get(anyString())).thenReturn(null);
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        RedisTokenBucketService tokenBucketService = mock(RedisTokenBucketService.class);
        Instant retryAt = Instant.now().plusSeconds(60);
        when(tokenBucketService.acquire(anyString(), any(Duration.class), anyInt())).thenReturn(
                new RedisTokenBucketService.Admission(false, "local_rate_limit", retryAt));
        KLineService service = new KLineService(
                List.of(source), redisTemplate, healthService, meterRegistry, tokenBucketService, null, Runnable::run, new KLineExecutionProperties());

        KLineQueryResult result = service.getKLineDataResult("sz300750", "day", 3);

        assertTrue(result.data().isEmpty());
        assertEquals("rate_limited", result.outcome());
        assertTrue(result.retryableFailure());
        assertEquals(0, source.callCount.get(), "token bucket 拒绝时不应调用数据源");
        verify(tokenBucketService).acquire("eastmoney", Duration.ofSeconds(2), 1);
        assertEquals("eastmoney", result.failureSource());
        assertEquals("local_rate_limit", result.failureReason());
        assertEquals(retryAt, result.retryAt());
    }

    @Test
    void upstreamRateLimitPreservesReasonAndRetryTimeOnFirstFailure() {
        var source = new SequenceDataSource("BaiduKLine", 2, List.of()) {
            @Override public List<KLineData> getKLineData(String code, String period, int days) {
                throw new MarketDataAccessException(getName(), "kline", "limited",
                        new com.stock.crawler.exception.ProviderRateLimitException("finance.pae.baidu.com", Duration.ofMinutes(30)));
            }
        };
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        var service = new KLineService(List.of(source), redisTemplate, healthService, meterRegistry,
                null, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getKLineDataResult("sz300750", "day", 3);
        assertEquals("rate_limited", result.outcome());
        assertEquals("BaiduKLine", result.failureSource());
        assertEquals("upstream_cooldown", result.failureReason());
        assertTrue(result.retryAt().isAfter(Instant.now().plusSeconds(1700)));
    }

    @Test
    void localBudgetRejectionStillTriesAnotherCapableProvider() {
        var limited = new SequenceDataSource("BaiduKLine", 2, List.of());
        var fallback = new SequenceDataSource("Sina", 3, List.of(kline("2026-07-10", "10")));
        var tokens = mock(RedisTokenBucketService.class);
        when(tokens.acquire("baidu", Duration.ofSeconds(5), 1)).thenReturn(
                new RedisTokenBucketService.Admission(false, "upstream_cooldown", Instant.now().plusSeconds(1800)));
        when(tokens.acquire("sina", Duration.ofSeconds(1), 1)).thenReturn(
                new RedisTokenBucketService.Admission(true, null, null));
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(limited, fallback));
        var service = new KLineService(List.of(limited, fallback), redisTemplate, healthService, meterRegistry,
                tokens, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getKLineDataResult("sz300750", "day", 1);
        assertEquals("fresh", result.outcome());
        assertEquals("Sina", result.source());
        assertEquals(0, limited.callCount.get());
        assertNull(result.retryAt());
    }

    @Test
    void unsupportedInstrumentNeverSpendsProviderToken() {
        SequenceDataSource unsupported = new SequenceDataSource("Tencent", 0, List.of()) {
            @Override public boolean supportsKLine(String stockCode, String period) { return false; }
        };
        SequenceDataSource baidu = new SequenceDataSource("BaiduKLine", 2, List.of(kline("2026-07-10", "10")));
        var tokens = mock(RedisTokenBucketService.class);
        when(tokens.acquire("baidu", Duration.ofSeconds(5), 1))
                .thenReturn(new RedisTokenBucketService.Admission(true, null, null));
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(unsupported, baidu));
        var service = new KLineService(List.of(unsupported, baidu), redisTemplate, healthService, meterRegistry,
                tokens, null, Runnable::run, new KLineExecutionProperties());
        assertEquals("fresh", service.getKLineDataResult("sz300750", "day", 1).outcome());
        assertEquals(0, unsupported.callCount.get());
        org.mockito.Mockito.verify(tokens, org.mockito.Mockito.never()).acquire(
                org.mockito.ArgumentMatchers.eq("tencent"), any(), anyInt());
    }

    @Test
    void invalidSourceResponseFallsBackAsAWholeInsteadOfKeepingGoodRows() {
        KLineData bad = kline("2026-07-09", "9"); bad.setClose(null);
        SequenceDataSource primary = new SequenceDataSource("primary", 1,
                List.of(bad, kline("2026-07-10", "10")));
        SequenceDataSource fallback = new SequenceDataSource("fallback", 2, List.of(kline("2026-07-10", "12")));
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(primary, fallback));
        var service = new KLineService(List.of(primary, fallback), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getKLineDataResult("sz300750", "day", 3);
        assertEquals("fallback", result.source());
        assertEquals(new BigDecimal("12"), result.data().getFirst().getClose());
        verify(healthService).markKLineFailure(anyString(), anyString(), anyString());
        assertEquals(1L, meterRegistry.get("agentinvest.market.kline.fetch")
                .tags("source", "primary", "period", "day", "outcome", "invalid_data").timer().count());
    }

    @Test
    void wrongInstrumentOrDuplicateResponseNeverEntersFreshOrStaleCache() {
        var wrong = new SequenceDataSource("wrong", 1, List.of(kline("sh000001", "2026-07-10", "10")));
        var duplicate = new SequenceDataSource("duplicate", 2,
                List.of(kline("2026-07-10", "10"), kline("2026-07-10", "10")));
        var service = new KLineService(List.of(wrong, duplicate), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getKLineDataResult("sz300750", "day", 3);
        assertTrue(result.data().isEmpty()); assertEquals("error", result.outcome()); assertTrue(result.retryableFailure());
        verify(valueOperations, never()).set(anyString(), any(), any(Duration.class));
    }

    @Test
    void corruptFreshAndStalePayloadsAreBothRejectedAndEvicted() {
        String fresh = "market:kline:v6:sz300750:day:3", stale = "market:kline:v6:stale:sz300750:day:3";
        KLineData wrongPeriod = kline("2026-07-10", "10"); wrongPeriod.setPeriod("month");
        when(valueOperations.get(fresh)).thenReturn(cached(List.of(kline("2026-07-10", "10"), Map.of("close", 12))));
        when(valueOperations.get(stale)).thenReturn(cached(List.of(wrongPeriod)));
        var service = new KLineService(List.of(), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        assertTrue(service.getKLineData("sz300750", "day", 3).isEmpty());
        verify(redisTemplate).delete(fresh); verify(redisTemplate).delete(stale);
    }

    @Test
    void invalidFreshCacheRefetchesAndCallerMutationCannotPoisonCaffeine() {
        KLineData wrong = kline("2026-07-10", "10"); wrong.setLow(new BigDecimal("20"));
        String fresh = "market:kline:v6:sz300750:day:3";
        when(valueOperations.get(fresh)).thenReturn(cached(List.of(wrong)));
        var source = new SequenceDataSource("daily", 1, List.of(kline("2026-07-10", "12")));
        var service = new KLineService(List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        service.getKLineData("sz300750", "day", 3).getFirst().setClose(BigDecimal.ZERO);
        when(valueOperations.get(anyString())).thenReturn(null);
        assertEquals(new BigDecimal("12"), service.getKLineData("sz300750", "day", 3).getFirst().getClose());
        assertEquals(1, source.callCount.get());
        verify(redisTemplate).delete(fresh);
    }

    @Test
    void migrationDoesNotReadOldFreshOrStaleNamespacesForStocksOrIndices() {
        when(valueOperations.get(anyString())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return key.contains(":v6:") ? null : List.of(kline("2026-07-10", "10"));
        });
        var service = new KLineService(List.of(), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        assertTrue(service.getKLineData("sz300750", "day", 3).isEmpty());
        assertTrue(service.getKLineData("sh000001", "day", 3).isEmpty());
        verify(valueOperations).get("market:kline:v6:stale:sz300750:day:3");
        verify(valueOperations).get("market:kline:index:v6:stale:sh000001:day:3");
        verify(valueOperations, never()).get("market:kline:sz300750:day:3");
        verify(valueOperations, never()).get("market:kline:stale:sz300750:day:3");
        verify(valueOperations, never()).get("market:kline:v3:sz300750:day:3");
        verify(valueOperations, never()).get("market:kline:v3:stale:sz300750:day:3");
        verify(valueOperations, never()).get("market:kline:index:v3:sh000001:day:3");
        verify(valueOperations, never()).get("market:kline:index:v3:stale:sh000001:day:3");
        verify(valueOperations, never()).get("market:kline:index:v2:sh000001:day:3");
        verify(valueOperations, never()).get("market:kline:index:v2:stale:sh000001:day:3");
    }

    @Test
    void redisHitPreservesProviderAndOriginalFetchTime() {
        Instant fetchedAt = Instant.now().minusSeconds(50);
        when(valueOperations.get("market:kline:v6:sz300750:day:3")).thenReturn(
                new KLineCacheEntry(List.of(kline("2026-07-10", "10")), "Sina", fetchedAt));
        var service = new KLineService(List.of(), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getKLineDataResult("sz300750", "day", 3);
        assertEquals("Sina", result.source());
        assertEquals(fetchedAt, result.fetchedAt());
        assertEquals("redis", result.cacheTier());
        assertFalse(result.stale());
    }

    @Test
    void expiredFreshSnapshotCanOnlyBeServedAsStaleAndCarriesFailureReason() {
        Instant fetchedAt = Instant.now().minusSeconds(600);
        var entry = new KLineCacheEntry(List.of(kline("2026-07-10", "10")), "Sina", fetchedAt);
        when(valueOperations.get(anyString())).thenReturn(entry);
        var service = new KLineService(List.of(), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        var result = service.getKLineDataResult("sz300750", "day", 3);
        assertTrue(result.stale());
        assertEquals("unavailable", result.fallbackReason());
        assertEquals(fetchedAt, result.fetchedAt());
        assertEquals("Sina", result.source());
        verify(redisTemplate).delete("market:kline:v6:sz300750:day:3");
    }

    @Test
    void futureOrExpiredStaleSnapshotsAreNeverReturned() {
        for (Instant fetchedAt : List.of(Instant.now().plusSeconds(3600), Instant.now().minusSeconds(604801))) {
            when(valueOperations.get(anyString())).thenReturn(
                    new KLineCacheEntry(List.of(kline("2026-07-10", "10")), "Sina", fetchedAt));
            var service = new KLineService(List.of(), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
            assertTrue(service.getKLineDataResult("sz300750", "day", 3).data().isEmpty());
        }
    }

    @Test
    void caffeineHitDoesNotChangeFetchTimeOrExtendStaleLifetime() {
        var source = new SequenceDataSource("Sina", 1, List.of(kline("2026-07-10", "10")));
        when(healthService.getAvailableKLineSources("day")).thenReturn(List.of(source));
        var service = new KLineService(List.of(source), redisTemplate, healthService, meterRegistry, null, null, Runnable::run, new KLineExecutionProperties());
        var first = service.getKLineDataResult("sz300750", "day", 3);
        var second = service.getKLineDataResult("sz300750", "day", 3);
        assertEquals(first.fetchedAt(), second.fetchedAt());
        assertEquals(1, source.callCount.get());
        var entries = org.mockito.ArgumentCaptor.forClass(KLineCacheEntry.class);
        var ttls = org.mockito.ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations, org.mockito.Mockito.times(4)).set(anyString(), entries.capture(), ttls.capture());
        assertTrue(entries.getAllValues().stream().allMatch(e -> first.fetchedAt().equals(e.fetchedAt())));
        assertTrue(ttls.getAllValues().stream().allMatch(ttl -> ttl.compareTo(Duration.ofDays(7)) < 0));
    }

    private static Map<String, Object> cached(List<?> data) {
        return Map.of("data", data, "source", "Sina", "fetchedAt", Instant.now().minusSeconds(10).toString());
    }

    private static KLineData kline(String date, String close) {
        return kline("sz300750", date, close);
    }

    private static KLineData kline(String code, String date, String close) {
        BigDecimal price = new BigDecimal(close);
        return KLineData.builder()
                .code(code)
                .date(LocalDate.parse(date))
                .open(price)
                .high(price)
                .low(price)
                .close(price)
                .volume(100L)
                .amount(BigDecimal.TEN)
                .turnoverRate(BigDecimal.ONE)
                .period("day")
                .build();
    }

    private static class SequenceDataSource implements MarketDataSource {
        private final String name;
        private final int priority;
        private final List<List<KLineData>> responses;
        protected final AtomicInteger callCount = new AtomicInteger();
        private String requestedPeriod;
        private int requestedDays;

        @SafeVarargs
        private SequenceDataSource(String name, int priority, List<KLineData>... responses) {
            this.name = name;
            this.priority = priority;
            this.responses = List.of(responses);
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public List<StockQuote> getRealTimeQuotes(List<String> stockCodes) {
            return List.of();
        }

        @Override
        public List<KLineData> getKLineData(String stockCode, String period, int days) {
            int callIndex = callCount.getAndIncrement();
            requestedPeriod = period;
            requestedDays = days;
            return responses.get(Math.min(callIndex, responses.size() - 1));
        }

        @Override
        public List<StockQuote> searchStock(String keyword) {
            return List.of();
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public int getPriority() {
            return priority;
        }
    }
}
