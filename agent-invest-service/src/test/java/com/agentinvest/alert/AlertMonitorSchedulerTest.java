package com.agentinvest.alert;

import com.agentinvest.market.infrastructure.RedisLeaseService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AlertMonitorSchedulerTest {

    @Test
    void skipsPriceScanWhenAnotherInstanceOwnsTheLease() {
        AlertMonitorService monitorService = mock(AlertMonitorService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        Executor priceExecutor = Runnable::run;
        Executor technicalExecutor = Runnable::run;
        when(leaseService.tryAcquire("market:lease:alert-price-scan", Duration.ofSeconds(30)))
                .thenReturn(Optional.empty());
        AlertMonitorScheduler scheduler = new AlertMonitorScheduler(
                monitorService, leaseService, priceExecutor, technicalExecutor, noMeterRegistry());

        scheduler.schedulePriceScan();

        verify(monitorService, never()).checkPriceAlerts();
    }

    @Test
    void runsTechnicalScanOnceAndReleasesTheLease() {
        AlertMonitorService monitorService = mock(AlertMonitorService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        Executor priceExecutor = Runnable::run;
        Executor technicalExecutor = Runnable::run;
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire("market:lease:alert-technical-scan", Duration.ofSeconds(120)))
                .thenReturn(Optional.of(lease));
        AlertMonitorScheduler scheduler = new AlertMonitorScheduler(
                monitorService, leaseService, priceExecutor, technicalExecutor, noMeterRegistry());

        scheduler.scheduleTechnicalScan();

        verify(monitorService).checkTechnicalAlerts();
        verify(lease).close();
    }

    @Test
    void schedulerOnlySubmitsPriceWorkToTheDedicatedExecutor() {
        AlertMonitorService monitorService = mock(AlertMonitorService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        Executor priceExecutor = mock(Executor.class);
        Executor technicalExecutor = mock(Executor.class);
        AlertMonitorScheduler scheduler = new AlertMonitorScheduler(
                monitorService, leaseService, priceExecutor, technicalExecutor, noMeterRegistry());

        scheduler.schedulePriceScan();

        verify(priceExecutor).execute(org.mockito.ArgumentMatchers.any(Runnable.class));
        verify(leaseService, never()).tryAcquire(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Duration.class));
        verify(technicalExecutor, never()).execute(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void renewsLeaseWhileScanIsStillRunning() {
        AlertMonitorService monitorService = mock(AlertMonitorService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        Duration ttl = Duration.ofMillis(60);
        CountDownLatch renewed = new CountDownLatch(1);
        when(leaseService.tryAcquire("test:alert-scan", ttl)).thenReturn(Optional.of(lease));
        when(lease.renew(ttl)).thenAnswer(invocation -> {
            renewed.countDown();
            return true;
        });
        AlertMonitorScheduler scheduler = new AlertMonitorScheduler(
                monitorService, leaseService, Runnable::run, Runnable::run, noMeterRegistry());

        try {
            ReflectionTestUtils.invokeMethod(
                    scheduler,
                    "runWithLease",
                    "test:alert-scan",
                    ttl,
                    (Runnable) () -> await(renewed));

            assertThat(renewed.getCount()).isZero();
            verify(lease, atLeastOnce()).renew(ttl);
        } finally {
            shutdownRenewalScheduler(scheduler);
        }
    }

    @Test
    void recordsSuccessfulPriceScanMetric() {
        AlertMonitorService monitorService = mock(AlertMonitorService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        @SuppressWarnings("unchecked")
        ObjectProvider<MeterRegistry> registryProvider = mock(ObjectProvider.class);
        when(registryProvider.getIfAvailable()).thenReturn(registry);
        when(leaseService.tryAcquire("market:lease:alert-price-scan", Duration.ofSeconds(30)))
                .thenReturn(Optional.of(lease));
        AlertMonitorScheduler scheduler = new AlertMonitorScheduler(
                monitorService, leaseService, Runnable::run, Runnable::run, registryProvider);
        scheduler.registerMetrics();

        try {
            scheduler.schedulePriceScan();

            assertThat(registry.get("agentinvest.alert.scan")
                    .tag("scan", "price")
                    .tag("outcome", "success")
                    .counter()
                    .count()).isEqualTo(1D);
        } finally {
            shutdownRenewalScheduler(scheduler);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(500, TimeUnit.MILLISECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("scan wait interrupted", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MeterRegistry> noMeterRegistry() {
        return mock(ObjectProvider.class);
    }

    private static void shutdownRenewalScheduler(AlertMonitorScheduler scheduler) {
        try {
            ReflectionTestUtils.invokeMethod(scheduler, "shutdown");
        } catch (IllegalStateException ignored) {
            // RED stage: production code does not own a renewal scheduler yet.
        }
    }
}
