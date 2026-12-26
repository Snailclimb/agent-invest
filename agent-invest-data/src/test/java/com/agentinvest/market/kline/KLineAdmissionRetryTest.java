package com.agentinvest.market.kline;

import com.agentinvest.market.health.DataSourceHealthService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.stock.crawler.util.RequestDeadline;
import java.util.Optional;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.util.CrawlerRequestPolicy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KLineAdmissionRetryTest {
    private static final String CODE = "sh600519";
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private MarketDataSource source() {
        var source = mock(MarketDataSource.class);
        when(source.getName()).thenReturn("Sina");
        when(source.isAvailable()).thenReturn(true);
        when(source.supportsKLine(anyString(), eq("day"))).thenReturn(true);
        when(source.maxDailyKLineBars()).thenReturn(1000);
        return source;
    }
    private List<KLineData> bars(String code) {
        return List.of(KLineData.builder().code(code).period("day").date(LocalDate.of(2026, 10, 29))
                .open(BigDecimal.TEN).high(BigDecimal.TEN).low(BigDecimal.TEN).close(BigDecimal.TEN).build());
    }
    @SuppressWarnings("unchecked")
    private KLineService service(MarketDataSource source, RedisTokenBucketService tokens,
            KLineExecutionProperties props, KLineAdmissionRetryExecutor runner) {
        return service(source, tokens, props, runner, null);
    }
    @SuppressWarnings("unchecked")
    private KLineService service(MarketDataSource source, RedisTokenBucketService tokens,
            KLineExecutionProperties props, KLineAdmissionRetryExecutor runner,
            RedisProviderConcurrencyService concurrency) {
        var redis = mock(RedisTemplate.class);
        var values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var health = mock(DataSourceHealthService.class);
        when(health.getAvailableKLineSources("day")).thenReturn(List.of(source));
        var service = new KLineService(List.of(source), redis, health, registry, tokens, concurrency, Runnable::run, props);
        service.setAdmissionRetryExecutor(runner);
        return service;
    }
    private KLineExecutionProperties properties() {
        var props = new KLineExecutionProperties();
        props.getAdmissionRetry().setEnabled(true);
        return props;
    }

    @Test void localLimitRecoversWithSingleFlightAndRealFetchMetadata() throws Exception {
        var source = source(); var tokens = mock(RedisTokenBucketService.class);
        when(tokens.acquire(anyString(), any(), anyInt()))
                .thenReturn(new RedisTokenBucketService.Admission(false, "local_rate_limit", Instant.now()))
                .thenReturn(new RedisTokenBucketService.Admission(true, null, null));
        when(source.getKLineData(anyString(), eq("day"), anyInt(), any(CrawlerRequestPolicy.class)))
                .thenAnswer(call -> bars(call.getArgument(0)));
        var scheduler = new ManualRetryScheduler();
        try (var runner = new KLineAdmissionRetryExecutor(Runnable::run, scheduler, 4, registry)) {
            var service = service(source, tokens, properties(), runner);
            var first = CompletableFuture.supplyAsync(() -> service.getKLineDataResult(CODE, "day", 60));
            scheduler.awaitPending(2);
            var second = CompletableFuture.supplyAsync(() -> service.getKLineDataResult(CODE, "day", 60));
            scheduler.fireRetry();
            var result = first.get(3, TimeUnit.SECONDS);
            assertFalse(result.stale()); assertNotNull(result.fetchedAt());
            assertEquals("Sina", result.source());
            assertEquals(result.fetchedAt(), second.get(3, TimeUnit.SECONDS).fetchedAt());
            verify(source, times(1)).getKLineData(anyString(), anyString(), anyInt(), any(CrawlerRequestPolicy.class));
            verify(tokens, times(2)).acquire(anyString(), any(), anyInt());
            assertEquals(0, scheduler.pending());
        }
    }

    @Test void cancelledWaiterDoesNotCancelSharedRetry() throws Exception {
        var source = source(); var tokens = mock(RedisTokenBucketService.class);
        when(tokens.acquire(anyString(), any(), anyInt()))
                .thenReturn(new RedisTokenBucketService.Admission(false, "local_rate_limit", Instant.now()))
                .thenReturn(new RedisTokenBucketService.Admission(true, null, null));
        when(source.getKLineData(anyString(), anyString(), anyInt(), any(CrawlerRequestPolicy.class)))
                .thenReturn(bars(CODE));
        var scheduler = new ManualRetryScheduler();
        try (var runner = new KLineAdmissionRetryExecutor(Runnable::run, scheduler, 4, registry)) {
            var service = service(source, tokens, properties(), runner);
            var waiterResult = new java.util.concurrent.atomic.AtomicReference<KLineQueryResult>();
            Thread waiter = new Thread(() -> waiterResult.set(service.getKLineDataResult(CODE,"day",60)));
            waiter.start(); scheduler.awaitPending(2);
            waiter.interrupt(); waiter.join(2000); assertFalse(waiter.isAlive());
            assertEquals("interrupted", waiterResult.get().outcome());
            var other = CompletableFuture.supplyAsync(() -> service.getKLineDataResult(CODE,"day",60));
            scheduler.fireRetry();
            assertEquals("fresh", other.get(3,TimeUnit.SECONDS).outcome());
            verify(source,times(1)).getKLineData(anyString(),anyString(),anyInt(),any(CrawlerRequestPolicy.class));
        }
    }

    @Test void longCooldownCoordinationFailureAndDisabledFlagDoNotRetry() {
        for (String reason : List.of("upstream_cooldown", "coordination_unavailable", "disabled")) {
            var source = source(); var tokens = mock(RedisTokenBucketService.class);
            var props = properties();
            if (reason.equals("disabled")) props.getAdmissionRetry().setEnabled(false);
            when(tokens.acquire(anyString(), any(), anyInt())).thenReturn(new RedisTokenBucketService.Admission(
                    false, reason.equals("disabled") ? "local_rate_limit" : reason, Instant.now().plusSeconds(1800)));
            var scheduler = new ManualRetryScheduler();
            try (var runner = new KLineAdmissionRetryExecutor(Runnable::run, scheduler, 4, registry)) {
                var result = service(source,tokens,props,runner).getKLineDataResult(CODE,"day",60);
                assertTrue(result.data().isEmpty()); assertEquals(0,scheduler.pending());
                verify(tokens,times(1)).acquire(anyString(),any(),anyInt());
                verify(source,never()).getKLineData(anyString(),anyString(),anyInt(),any(CrawlerRequestPolicy.class));
            }
        }
    }

    @Test void repeatedAdmissionFailureStopsAtTwoAdditionalAttempts() throws Exception {
        var source = source(); var tokens = mock(RedisTokenBucketService.class);
        when(tokens.acquire(anyString(), any(), anyInt())).thenAnswer(_ ->
                new RedisTokenBucketService.Admission(false,"local_rate_limit",Instant.now()));
        var scheduler = new ManualRetryScheduler();
        try (var runner = new KLineAdmissionRetryExecutor(Runnable::run,scheduler,4,registry)) {
            var service = service(source,tokens,properties(),runner);
            var result=CompletableFuture.supplyAsync(()->service.getKLineDataResult(CODE,"day",60));
            scheduler.awaitPending(2);scheduler.fireRetry();scheduler.fireRetry();
            assertEquals("rate_limited",result.get(3,TimeUnit.SECONDS).outcome());
            verify(tokens,times(3)).acquire(anyString(),any(),anyInt());
            assertEquals(0,scheduler.pending());
        }
    }

    @Test void noExtraHttpRetryAfterDeferredAdmissionSucceeds() throws Exception {
        var source = source(); var tokens = mock(RedisTokenBucketService.class);
        when(tokens.acquire(anyString(), any(), anyInt()))
                .thenReturn(new RedisTokenBucketService.Admission(false,"local_rate_limit",Instant.now()))
                .thenReturn(new RedisTokenBucketService.Admission(true,null,null));
        when(source.getKLineData(anyString(),anyString(),anyInt(),any(CrawlerRequestPolicy.class)))
                .thenThrow(new IllegalStateException("upstream failure"));
        var scheduler = new ManualRetryScheduler();
        try (var runner=new KLineAdmissionRetryExecutor(Runnable::run,scheduler,4,registry)) {
            var service=service(source,tokens,properties(),runner);
            var future=CompletableFuture.supplyAsync(()->service.getKLineDataResult(CODE,"day",60));
            scheduler.awaitPending(2);scheduler.fireRetry();
            assertEquals("error",future.get(3,TimeUnit.SECONDS).outcome());
            verify(source,times(1)).getKLineData(anyString(),anyString(),anyInt(),any(CrawlerRequestPolicy.class));
            assertEquals(0,scheduler.pending());
        }
    }

    @Test void insufficientRemainingBudgetAndLongWaitSkipRetry() {
        for (Duration delay:List.of(Duration.ofMillis(200),Duration.ofSeconds(5))) {
            var source=source();var tokens=mock(RedisTokenBucketService.class);var props=properties();
            props.setFetchBudget(Duration.ofMillis(500));
            when(tokens.acquire(anyString(),any(),anyInt())).thenReturn(new RedisTokenBucketService.Admission(
                    false,"local_rate_limit",Instant.now().plus(delay)));
            var scheduler=new ManualRetryScheduler();
            try(var runner=new KLineAdmissionRetryExecutor(Runnable::run,scheduler,4,registry)) {
                assertEquals("rate_limited",service(source,tokens,props,runner).getKLineDataResult(CODE,"day",60).outcome());
                verify(tokens,times(1)).acquire(anyString(),any(),anyInt());assertEquals(0,scheduler.pending());
            }
        }
    }
    @Test void threeHoldingsShareBoundedAdmissionRecovery() throws Exception {
        var source=source();var tokens=mock(RedisTokenBucketService.class);var admissions=new AtomicInteger();
        when(tokens.acquire(anyString(),any(),anyInt())).thenAnswer(_ -> admissions.incrementAndGet() <= 3
                ? new RedisTokenBucketService.Admission(false,"local_rate_limit",Instant.now())
                : new RedisTokenBucketService.Admission(true,null,null));
        when(source.getKLineData(anyString(),anyString(),anyInt(),any(CrawlerRequestPolicy.class)))
                .thenAnswer(call -> bars(call.getArgument(0)));
        var scheduler=new ManualRetryScheduler();
        try(var runner=new KLineAdmissionRetryExecutor(Runnable::run,scheduler,3,registry)) {
            var service=service(source,tokens,properties(),runner);
            var queries=List.of("sh600519","sz300750","sz002594").stream()
                    .map(code -> CompletableFuture.supplyAsync(() -> service.getKLineDataResult(code,"day",60))).toList();
            scheduler.awaitPending(6);
            for(int i=0;i<3;i++)scheduler.fireRetry();
            for(var query:queries)assertEquals("fresh",query.get(3,TimeUnit.SECONDS).outcome());
            verify(tokens,times(6)).acquire(anyString(),any(),anyInt());
            verify(source,times(3)).getKLineData(anyString(),anyString(),anyInt(),any(CrawlerRequestPolicy.class));
            assertEquals(0,scheduler.pending());
        }
    }

    @Test void busyAdmissionRecoversAndDoesNotHoldPermitDuringDelay() throws Exception {
        for (boolean busy : List.of(true, false)) {
            var source = source();
            var tokens = mock(RedisTokenBucketService.class);
            var concurrency = mock(RedisProviderConcurrencyService.class);
            var firstPermit = mock(RedisProviderConcurrencyService.Permit.class);
            var secondPermit = mock(RedisProviderConcurrencyService.Permit.class);
            when(concurrency.tryAcquire(anyString(), anyInt(), any(), any(RequestDeadline.class)))
                    .thenReturn(busy ? Optional.empty() : Optional.of(firstPermit))
                    .thenReturn(Optional.of(secondPermit));
            if (busy) {
                when(tokens.acquire(anyString(), any(), anyInt()))
                        .thenReturn(new RedisTokenBucketService.Admission(true, null, null));
            } else {
                when(tokens.acquire(anyString(), any(), anyInt()))
                        .thenReturn(new RedisTokenBucketService.Admission(false, "local_rate_limit", Instant.now()))
                        .thenReturn(new RedisTokenBucketService.Admission(true, null, null));
            }
            when(source.getKLineData(anyString(), anyString(), anyInt(), any(CrawlerRequestPolicy.class)))
                    .thenReturn(bars(CODE));
            var scheduler = new ManualRetryScheduler();
            try (var runner = new KLineAdmissionRetryExecutor(Runnable::run, scheduler, 4, registry)) {
                var service = service(source, tokens, properties(), runner, concurrency);
                var future = CompletableFuture.supplyAsync(() -> service.getKLineDataResult(CODE, "day", 60));
                scheduler.awaitPending(2);
                if (!busy) verify(firstPermit).close();
                verify(source, never()).getKLineData(anyString(), anyString(), anyInt(), any(CrawlerRequestPolicy.class));
                scheduler.fireRetry();
                assertEquals("fresh", future.get(3, TimeUnit.SECONDS).outcome());
                verify(secondPermit).close();
                verify(concurrency, times(2)).tryAcquire(anyString(), anyInt(), any(), any(RequestDeadline.class));
                verify(tokens, times(busy ? 1 : 2)).acquire(anyString(), any(), anyInt());
            }
        }
    }

    @Test void negativeOrUnboundedRetryConfigurationIsRejected() {
        var props=properties();props.getAdmissionRetry().setMaxAttempts(5);
        assertThrows(IllegalArgumentException.class,props::validate);
        props.getAdmissionRetry().setMaxAttempts(2);props.getAdmissionRetry().setMaxTotalWait(Duration.ofSeconds(6));
        assertThrows(IllegalArgumentException.class,props::validate);
        props.getAdmissionRetry().setMaxTotalWait(Duration.ZERO);props.getAdmissionRetry().setMinRequestBudget(Duration.ZERO);
        assertThrows(IllegalArgumentException.class,props::validate);
    }
}
