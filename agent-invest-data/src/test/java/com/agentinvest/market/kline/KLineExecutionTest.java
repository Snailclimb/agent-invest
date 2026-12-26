package com.agentinvest.market.kline;

import com.agentinvest.market.health.DataSourceHealthService;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.util.CrawlerRequestPolicy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KLineExecutionTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    @SuppressWarnings("unchecked")
    private KLineService service(List<MarketDataSource> sources, java.util.concurrent.Executor executor, Duration budget) {
        return service(sources, executor, budget, null, null);
    }
    @SuppressWarnings("unchecked")
    private KLineService service(List<MarketDataSource> sources, java.util.concurrent.Executor executor, Duration budget,
            RedisTokenBucketService tokens, RedisProviderConcurrencyService concurrency) {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var health = mock(DataSourceHealthService.class);
        when(health.getAvailableKLineSources("day")).thenReturn(sources);
        var props = new KLineExecutionProperties(); props.setFetchBudget(budget);
        return new KLineService(sources, redis, health, registry, tokens, concurrency, executor, props);
    }
    private MarketDataSource source(String name) {
        var source = mock(MarketDataSource.class);
        when(source.getName()).thenReturn(name);
        when(source.isAvailable()).thenReturn(true);
        when(source.supportsKLinePeriod("day")).thenReturn(true);
        when(source.supportsKLine(anyString(), eq("day"))).thenReturn(true);
        when(source.maxDailyKLineBars()).thenReturn(1000);
        return source;
    }
    private List<KLineData> bars(String code) {
        return List.of(KLineData.builder().code(code).period("day").date(LocalDate.of(2026, 9, 30))
                .open(BigDecimal.TEN).high(BigDecimal.TEN).low(BigDecimal.TEN).close(BigDecimal.TEN).build());
    }
    private ThreadPoolExecutor executor(int workers, int queue) {
        return new ThreadPoolExecutor(workers, workers, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queue),
                Thread.ofPlatform().daemon(true).factory(), new ThreadPoolExecutor.AbortPolicy());
    }

    @Test
    void fallbackReceivesSameDeadlineAndOneAttemptPolicy() {
        var first = source("first"); var second = source("second");
        var captured = new AtomicReference<CrawlerRequestPolicy>();
        when(first.getKLineData(anyString(), eq("day"), anyInt(), any())).thenAnswer(call -> {
            captured.set(call.getArgument(3)); return List.of();
        });
        when(second.getKLineData(anyString(), eq("day"), anyInt(), any())).thenAnswer(call -> {
            CrawlerRequestPolicy policy = call.getArgument(3);
            assertSame(captured.get().deadline(), policy.deadline());
            assertEquals(1, policy.maxAttempts());
            return bars(call.getArgument(0));
        });
        var result = service(List.of(first, second), Runnable::run, Duration.ofSeconds(1))
                .getKLineDataResult("sh600519", "day", 2);
        assertEquals("fresh", result.outcome()); assertEquals("second", result.source());
    }

    @Test
    void expiredProviderResultIsNotCachedAndDoesNotStartAnotherSource() throws Exception {
        var first = source("slow"); var second = source("unused");
        when(first.getKLineData(anyString(), eq("day"), anyInt(), any())).thenAnswer(call -> {
            CrawlerRequestPolicy policy = call.getArgument(3);
            TimeUnit.NANOSECONDS.sleep(policy.deadline().remainingNanos() + TimeUnit.MILLISECONDS.toNanos(10));
            return bars(call.getArgument(0));
        });
        var service = service(List.of(first, second), Runnable::run, Duration.ofMillis(100));
        assertEquals("timeout", service.getKLineDataResult("sh600519", "day", 2).outcome());
        assertEquals("timeout", service.getKLineDataResult("sh600519", "day", 2).outcome());
        verify(first, times(2)).getKLineData(anyString(), eq("day"), anyInt(), any());
        verify(second, never()).getKLineData(anyString(), anyString(), anyInt(), any());
    }

    @Test
    void fullQueueReturnsBusyAndExpiredQueuedWorkNeverCallsProvider() throws Exception {
        var source = source("held");
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), queued = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(source.getKLineData(anyString(), eq("day"), anyInt(), any())).thenAnswer(call -> {
            calls.incrementAndGet(); entered.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS)); return bars(call.getArgument(0));
        });
        var executor = new ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1),
                Thread.ofPlatform().daemon(true).factory(), new ThreadPoolExecutor.AbortPolicy()) {
            @Override public void execute(Runnable command) {
                super.execute(command); if (getQueue().size() == 1) queued.countDown();
            }
        };
        try {
            var service = service(List.of(source), executor, Duration.ofMillis(300));
            var first = CompletableFuture.supplyAsync(() -> service.getKLineDataResult("sh600519", "day", 2));
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            var second = CompletableFuture.supplyAsync(() -> service.getKLineDataResult("sz300750", "day", 2));
            assertTrue(queued.await(1, TimeUnit.SECONDS));
            assertEquals("busy", service.getKLineDataResult("sz000001", "day", 2).outcome());
            assertEquals("timeout", first.get(1, TimeUnit.SECONDS).outcome());
            assertEquals("timeout", second.get(1, TimeUnit.SECONDS).outcome());
            release.countDown();
            executor.shutdown(); assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    @Test
    void interruptingOneWaiterDoesNotCancelSharedFetchForAnother() throws Exception {
        var source = source("shared");
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), joined = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(source.getKLineData(anyString(), eq("day"), anyInt(), any())).thenAnswer(call -> {
            calls.incrementAndGet(); entered.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS)); return bars(call.getArgument(0));
        });
        var executor = executor(1, 2);
        try {
            var service = service(List.of(source), executor, Duration.ofSeconds(2));
            AtomicReference<KLineQueryResult> cancelled = new AtomicReference<>();
            Thread first = new Thread(() -> cancelled.set(service.getKLineDataResult("sh600519", "day", 2)));
            first.start(); assertTrue(entered.await(1, TimeUnit.SECONDS));
            var other = CompletableFuture.supplyAsync(() -> {
                joined.countDown(); return service.getKLineDataResult("sh600519", "day", 2);
            });
            assertTrue(joined.await(1, TimeUnit.SECONDS));
            first.interrupt(); first.join(1000);
            assertFalse(first.isAlive()); assertEquals("interrupted", cancelled.get().outcome());
            release.countDown(); assertEquals("fresh", other.get(1, TimeUnit.SECONDS).outcome());
            assertEquals(1, calls.get());
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    @Test
    void executorConfigurationRejectsUnboundedInputs() {
        var props = new KLineExecutionProperties(); props.setQueueCapacity(0);
        assertThrows(IllegalArgumentException.class, props::validate);
        props.setQueueCapacity(16); props.setFetchBudget(Duration.ofMinutes(1));
        assertThrows(IllegalArgumentException.class, props::validate);
    }

    @Test
    void lateRedisPermitIsReleasedWithoutSpendingTokenOrCallingSource() {
        var source = source("Tencent");
        var leases = mock(RedisLeaseService.class);
        var lease = mock(RedisLeaseService.Lease.class);
        var tokens = mock(RedisTokenBucketService.class);
        when(leases.tryAcquire(anyString(), any())).thenAnswer(call -> {
            TimeUnit.MILLISECONDS.sleep(180);
            return Optional.of(lease);
        });
        var result = service(List.of(source), Runnable::run, Duration.ofMillis(100), tokens,
                new RedisProviderConcurrencyService(leases)).getKLineDataResult("sh000001", "day", 2);
        assertEquals("timeout", result.outcome());
        verify(lease).close();
        verifyNoInteractions(tokens);
        verify(source, never()).getKLineData(anyString(), anyString(), anyInt(), any());
    }

    @Test
    void slowAvailabilityCheckDoesNotStartRedisAdmissionAfterDeadline() {
        var source = source("Tencent");
        when(source.isAvailable()).thenAnswer(call -> {
            TimeUnit.MILLISECONDS.sleep(180); return true;
        });
        var concurrency = mock(RedisProviderConcurrencyService.class);
        var tokens = mock(RedisTokenBucketService.class);
        var result = service(List.of(source), Runnable::run, Duration.ofMillis(100), tokens, concurrency)
                .getKLineDataResult("sh000001", "day", 2);
        assertEquals("timeout", result.outcome());
        verifyNoInteractions(concurrency, tokens);
    }

    @Test
    @SuppressWarnings("unchecked")
    void cancelledCallerDoesNotStartRedisStaleFallback() throws Exception {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var source = source("held");
        var health = mock(DataSourceHealthService.class);
        when(health.getAvailableKLineSources("day")).thenReturn(List.of(source));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(source.getKLineData(anyString(), anyString(), anyInt(), any())).thenAnswer(call -> {
            entered.countDown(); assertTrue(release.await(3, TimeUnit.SECONDS));
            return bars(call.getArgument(0));
        });
        var executor = executor(1, 1);
        var props = new KLineExecutionProperties(); props.setFetchBudget(Duration.ofSeconds(2));
        var service = new KLineService(List.of(source), redis, health, registry, null, null, executor, props);
        var result = new AtomicReference<KLineQueryResult>();
        Thread caller = new Thread(() -> result.set(service.getKLineDataResult("sh600519", "day", 2)));
        try {
            caller.start(); assertTrue(entered.await(1, TimeUnit.SECONDS));
            caller.interrupt(); caller.join(1000);
            assertFalse(caller.isAlive());
            assertEquals("interrupted", result.get().outcome());
            verify(values, times(1)).get(anyString()); // Initial cache read only, no stale read on cancellation.
        } finally {
            release.countDown(); caller.interrupt(); caller.join(1000); executor.shutdownNow();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void cancellationDuringCacheReadDoesNotSubmitSharedFetch() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> {
            Thread.currentThread().interrupt(); return null;
        });
        var executor = mock(java.util.concurrent.Executor.class);
        var health = mock(DataSourceHealthService.class);
        var service = new KLineService(List.of(), redis, health, registry, null, null, executor,
                new KLineExecutionProperties());
        try {
            assertEquals("interrupted", service.getKLineDataResult("sh600519", "day", 2).outcome());
            assertTrue(Thread.currentThread().isInterrupted());
            verify(values, times(1)).get(anyString());
            verifyNoInteractions(executor, health);
        } finally { Thread.interrupted(); }
    }
}
