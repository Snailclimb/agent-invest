package com.agentinvest.market.health;

import com.agentinvest.market.calendar.MarketSessionService;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockQuote;
import com.stock.crawler.model.TradingDayStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("数据源分能力健康状态测试")
class DataSourceHealthServiceTest {

    @Test
    @DisplayName("健康检查不应直接依赖市场日历服务形成 Bean 循环")
    void doesNotDependDirectlyOnMarketSessionService() {
        boolean hasDirectDependency = Arrays.stream(DataSourceHealthService.class.getDeclaredConstructors())
                .flatMap(constructor -> Arrays.stream(constructor.getParameterTypes()))
                .anyMatch(MarketSessionService.class::equals);

        assertFalse(hasDirectDependency);
    }

    @Test
    @DisplayName("健康探测的最短调度间隔应为一分钟且按完成时间延迟")
    void schedulesHealthChecksWithOneMinuteFixedDelay() throws NoSuchMethodException {
        Scheduled scheduled = DataSourceHealthService.class
                .getDeclaredMethod("performHealthCheck")
                .getAnnotation(Scheduled.class);

        assertEquals(60_000L, scheduled.fixedDelay());
    }

    @Test
    @DisplayName("集群租约或来源预算不可用时不应主动探测")
    void skipsProbeWhenProviderBudgetIsUnavailable() {
        StubDataSource source = new StubDataSource("Sina", 1, null, true);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire(
                "lease:market:health:probe", Duration.ofSeconds(50)))
                .thenReturn(java.util.Optional.of(lease));
        RedisTokenBucketService tokenBucketService = mock(RedisTokenBucketService.class);
        when(tokenBucketService.tryAcquire("sina", Duration.ofSeconds(1), 1))
                .thenReturn(false);
        DataSourceHealthService service =
                new DataSourceHealthService(List.of(source), leaseService, tokenBucketService);

        service.performHealthCheckNow();

        assertEquals(0, source.quoteCalls.get());
        assertEquals(0, source.klineCalls.get());
    }

    @Test
    @DisplayName("非交易时段健康探测应降频到五分钟")
    void throttlesOffHoursHealthChecksToFiveMinutes() {
        DataSourceHealthService service = new DataSourceHealthService(List.of());
        Instant offHours = Instant.parse("2026-07-10T00:00:00Z");

        assertTrue(service.shouldRunHealthCheck(offHours));
        assertFalse(service.shouldRunHealthCheck(offHours.plusSeconds(60)));
        assertTrue(service.shouldRunHealthCheck(offHours.plusSeconds(300)));
    }

    @Test
    @DisplayName("交易日历明确休市时健康探测应按非交易时段降频")
    void throttlesHealthChecksOnAPublicHoliday() {
        TradingCalendarCacheService tradingCalendarCacheService =
                mock(TradingCalendarCacheService.class);
        LocalDate holiday = LocalDate.of(2026, 10, 1);
        when(tradingCalendarCacheService.resolveLocal(holiday))
                .thenReturn(new com.agentinvest.market.calendar.TradingDayDecision(
                        TradingDayStatus.CLOSED,
                        "calendar:test",
                        Instant.parse("2026-09-30T00:00:00Z")));
        DataSourceHealthService service = new DataSourceHealthService(
                List.of(),
                null,
                null,
                null,
                Clock.systemUTC(),
                tradingCalendarCacheService);
        Instant holidayMorning = Instant.parse("2026-10-01T02:00:00Z");

        assertTrue(service.shouldRunHealthCheck(holidayMorning));
        assertFalse(service.shouldRunHealthCheck(holidayMorning.plusSeconds(60)));
        assertTrue(service.shouldRunHealthCheck(holidayMorning.plusSeconds(300)));
    }

    @Test
    @DisplayName("一个周期内已有真实调用的能力应跳过主动探测")
    void skipsCapabilityRecentlyUpdatedByARealRequest() {
        StubDataSource source = new StubDataSource("Sina", 1, null, true);
        DataSourceHealthService service = new DataSourceHealthService(List.of(source));
        service.markQuoteSuccess("Sina", 10);

        service.performHealthCheckNow();

        assertEquals(0, source.quoteCalls.get());
        assertEquals(1, source.klineCalls.get());
    }

    @Test
    @DisplayName("周 K 冷却不应影响同源报价和日 K")
    void isolatesHealthByCapability() {
        StubDataSource source = new StubDataSource("mixed", 1);
        DataSourceHealthService service = new DataSourceHealthService(List.of(source));

        service.markKLineFailure("mixed", "week", "simulated");
        service.markKLineFailure("mixed", "week", "simulated");
        service.markKLineFailure("mixed", "week", "simulated");

        assertTrue(service.getAvailableKLineSources("week").isEmpty());
        assertEquals(List.of(source), service.getAvailableKLineSources("day"));
        assertEquals(List.of(source), service.getAvailableQuoteSources());
        assertEquals("DEGRADED", service.getHealthStatus("mixed").status());
    }

    @Test
    @DisplayName("数据源排序应先看业务优先级再看平均延迟")
    void sortsByPriorityBeforeLatency() {
        StubDataSource preferred = new StubDataSource("preferred", 1);
        StubDataSource faster = new StubDataSource("faster", 2);
        DataSourceHealthService service = new DataSourceHealthService(List.of(faster, preferred));
        service.markKLineSuccess("preferred", "year", 1_000);
        service.markKLineSuccess("faster", "year", 1);

        List<MarketDataSource> available = service.getAvailableKLineSources("year");

        assertEquals(List.of(preferred, faster), available);
    }

    @Test
    @DisplayName("定时探测应跳过由真实请求维护状态的被动数据源")
    void scheduledCheckSkipsPassiveSources() throws InterruptedException {
        CountDownLatch activeCalls = new CountDownLatch(2);
        StubDataSource active = new StubDataSource("Sina", 1, activeCalls, true);
        StubDataSource eastMoney = new StubDataSource("EastMoney", 2, new CountDownLatch(1), true);
        StubDataSource index = new StubDataSource("EastMoneyIndex", -10, new CountDownLatch(1), true);
        StubDataSource baiduKLine = new StubDataSource("BaiduKLine", 3, new CountDownLatch(1), true);
        DataSourceHealthService service =
                new DataSourceHealthService(List.of(active, eastMoney, baiduKLine, index));

        service.performHealthCheck();

        assertTrue(activeCalls.await(2, TimeUnit.SECONDS));
        awaitSuccessCount(service, "Sina", 2);
        assertEquals(1, active.quoteCalls.get());
        assertEquals(1, active.klineCalls.get());
        assertEquals(0, eastMoney.quoteCalls.get());
        assertEquals(0, eastMoney.klineCalls.get());
        assertEquals(0, index.quoteCalls.get());
        assertEquals(0, baiduKLine.quoteCalls.get());
        assertEquals(0, baiduKLine.klineCalls.get());
        assertEquals(2, service.getHealthStatus("Sina").successCount());
    }

    @Test
    @DisplayName("定时探测的合法空响应不应触发冷却")
    void emptyProbeResponsesDoNotCoolDownSource() throws InterruptedException {
        CountDownLatch calls = new CountDownLatch(6);
        StubDataSource empty = new StubDataSource("empty", 1, calls, false);
        DataSourceHealthService service = new DataSourceHealthService(List.of(empty));

        service.performHealthCheckNow();
        service.performHealthCheckNow();
        service.performHealthCheckNow();

        assertTrue(calls.await(2, TimeUnit.SECONDS));
        assertEquals(3, empty.quoteCalls.get());
        assertEquals(3, empty.klineCalls.get());
        assertEquals(0, service.getHealthStatus("empty").failureCount());
        assertEquals(List.of(empty), service.getAvailableQuoteSources());
        assertEquals(List.of(empty), service.getAvailableKLineSources("day"));
    }

    @Test
    @DisplayName("健康汇总应支持 UNKNOWN、DEGRADED 和成功恢复")
    void aggregatesUnknownUnhealthyAndRecoveredStatus() {
        StubDataSource source = new StubDataSource("quote", 1);
        DataSourceHealthService service = new DataSourceHealthService(List.of(source));

        assertEquals("UNKNOWN", service.getHealthStatus("missing").status());
        service.markQuoteFailure("quote", "network");
        service.markQuoteFailure("quote", "network");
        service.markQuoteFailure("quote", "network");
        assertEquals("DEGRADED", service.getHealthStatus("quote").status());
        assertTrue(service.getAvailableQuoteSources().isEmpty());

        service.markQuoteSuccess("quote", 20);

        DataSourceHealthService.DataSourceHealthStatus recovered = service.getHealthStatus("quote");
        assertEquals("HEALTHY", recovered.status());
        assertEquals(20, recovered.averageLatencyMs());
        assertEquals(1, service.getAllHealthStatus().size());
        assertFalse(service.getAvailableKLineSources(null).isEmpty());
        assertFalse(service.getAvailableKLineSources("monthly").isEmpty());
        assertFalse(service.getAvailableKLineSources("y").isEmpty());
    }

    private void awaitSuccessCount(
            DataSourceHealthService service,
            String sourceName,
            int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (service.getHealthStatus(sourceName).successCount() < expected
                && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }

    private static class StubDataSource implements MarketDataSource {
        private final String name;
        private final int priority;
        private final CountDownLatch calls;
        private final boolean hasProbeData;
        private final AtomicInteger quoteCalls = new AtomicInteger();
        private final AtomicInteger klineCalls = new AtomicInteger();

        private StubDataSource(String name, int priority) {
            this(name, priority, null, false);
        }

        private StubDataSource(
                String name,
                int priority,
                CountDownLatch calls,
                boolean hasProbeData) {
            this.name = name;
            this.priority = priority;
            this.calls = calls;
            this.hasProbeData = hasProbeData;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public List<StockQuote> getRealTimeQuotes(List<String> stockCodes) {
            quoteCalls.incrementAndGet();
            countDown();
            return hasProbeData
                    ? List.of(StockQuote.builder().code(stockCodes.getFirst()).build())
                    : List.of();
        }

        @Override
        public List<KLineData> getKLineData(String stockCode, String period, int days) {
            klineCalls.incrementAndGet();
            countDown();
            return hasProbeData
                    ? List.of(KLineData.builder()
                            .code(stockCode)
                            .date(LocalDate.of(2026, 7, 10))
                            .open(BigDecimal.TEN)
                            .high(BigDecimal.TEN)
                            .low(BigDecimal.TEN)
                            .close(BigDecimal.TEN)
                            .period(period)
                            .build())
                    : List.of();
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

        private void countDown() {
            if (calls != null) {
                calls.countDown();
            }
        }
    }
}
