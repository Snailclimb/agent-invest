package com.agentinvest.analysis.verification;

import com.agentinvest.market.infrastructure.RedisLeaseService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.timeout;
import static org.mockito.ArgumentMatchers.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class AnalysisVerificationRunCoordinatorTest {

    @Test
    void run_executesBatchOnlyWhileHoldingDistributedLease() {
        AnalysisVerificationService verificationService = mock(AnalysisVerificationService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire(
                AnalysisVerificationRunCoordinator.LEASE_KEY,
                Duration.ofMinutes(30)))
                .thenReturn(Optional.of(lease));
        when(verificationService.verifyDueItems(eq(100), any(VerificationRunControl.class))).thenReturn(new AnalysisVerificationService.BatchResult(6, 0));
        AnalysisVerificationRunCoordinator coordinator =
                new AnalysisVerificationRunCoordinator(verificationService, leaseService, 30, new SimpleMeterRegistry());

        AnalysisVerificationRunCoordinator.RunResult result = coordinator.run(100);

        assertTrue(result.acquired());
        assertEquals(6, result.processed());
        verify(lease).close();
    }

    @Test
    void run_skipsBatchWhenAnotherInstanceOwnsLease() {
        AnalysisVerificationService verificationService = mock(AnalysisVerificationService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        when(leaseService.tryAcquire(
                AnalysisVerificationRunCoordinator.LEASE_KEY,
                Duration.ofMinutes(30)))
                .thenReturn(Optional.empty());
        AnalysisVerificationRunCoordinator coordinator =
                new AnalysisVerificationRunCoordinator(verificationService, leaseService, 30, new SimpleMeterRegistry());

        AnalysisVerificationRunCoordinator.RunResult result = coordinator.run(100);

        assertFalse(result.acquired());
        assertEquals(0, result.processed());
        verify(verificationService, never()).verifyDueItems(eq(100), any(VerificationRunControl.class));
    }

    @Test
    void run_renewsLeaseWhileBatchIsStillRunning() {
        AnalysisVerificationService verificationService = mock(AnalysisVerificationService.class);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        Duration ttl = Duration.ofMillis(90);
        when(leaseService.tryAcquire(AnalysisVerificationRunCoordinator.LEASE_KEY, ttl))
                .thenReturn(Optional.of(lease));
        when(lease.renew(ttl)).thenReturn(true);
        when(verificationService.verifyDueItems(eq(100), any(VerificationRunControl.class))).thenAnswer(invocation -> {
            Thread.sleep(220);
            return new AnalysisVerificationService.BatchResult(1, 0);
        });
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        AnalysisVerificationRunCoordinator coordinator =
                new AnalysisVerificationRunCoordinator(verificationService, leaseService, ttl, scheduler, new SimpleMeterRegistry());

        try {
            AnalysisVerificationRunCoordinator.RunResult result = coordinator.run(100);

            assertTrue(result.acquired());
            verify(lease, timeout(500).atLeast(2)).renew(ttl);
        } finally {
            scheduler.shutdownNow();
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void renewalFailurePermanentlyInvalidatesBatchAndReportsLeaseLost(boolean throwsError) {
        var service = mock(AnalysisVerificationService.class);
        var leases = mock(RedisLeaseService.class);
        var lease = mock(RedisLeaseService.Lease.class);
        var scheduler = mock(ScheduledExecutorService.class);
        var scheduled = mock(java.util.concurrent.ScheduledFuture.class);
        var renewal = new java.util.concurrent.atomic.AtomicReference<Runnable>();
        org.mockito.Mockito.doAnswer(inv -> {
            renewal.set(inv.getArgument(0));
            return scheduled;
        }).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any());
        var ttl = Duration.ofMinutes(30);
        when(leases.tryAcquire(AnalysisVerificationRunCoordinator.LEASE_KEY, ttl)).thenReturn(Optional.of(lease));
        if (throwsError) when(lease.renew(ttl)).thenThrow(new IllegalStateException("Redis unavailable"));
        else when(lease.renew(ttl)).thenReturn(false, true);
        when(service.verifyDueItems(eq(100), any())).thenAnswer(inv -> {
            VerificationRunControl control = inv.getArgument(1);
            assertTrue(control.isActive());
            renewal.get().run();
            assertFalse(control.isActive());
            renewal.get().run(); // 失效后不再续租，也不能恢复为有效。
            assertFalse(control.isActive());
            return new AnalysisVerificationService.BatchResult(2, 1);
        });
        var metrics = new SimpleMeterRegistry();
        var coordinator = new AnalysisVerificationRunCoordinator(service, leases, ttl, scheduler, metrics);
        var result = coordinator.run(100);
        assertEquals(AnalysisVerificationRunCoordinator.RunOutcome.LEASE_LOST, result.outcome());
        assertEquals(2, result.processed());
        assertEquals(1, result.stale());
        assertEquals(1.0, metrics.get("agentinvest.analysis.verification.runs").tag("outcome", "LEASE_LOST").counter().count());
        assertEquals(1.0, metrics.get("agentinvest.analysis.verification.stale_results").counter().count());
        assertTrue(metrics.find("agentinvest.analysis.verification.runs").tag("outcome", "COMPLETED").counter() == null);
        verify(lease).renew(ttl);
        verify(lease).close();
        verify(scheduled).cancel(false);
    }

    @Test
    void batchFailureCancelsRenewalAndReleasesLease() {
        var service = mock(AnalysisVerificationService.class);
        var leases = mock(RedisLeaseService.class);
        var lease = mock(RedisLeaseService.Lease.class);
        var scheduler = mock(ScheduledExecutorService.class);
        var scheduled = mock(java.util.concurrent.ScheduledFuture.class);
        org.mockito.Mockito.doReturn(scheduled).when(scheduler)
                .scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any());
        var ttl = Duration.ofMinutes(30);
        when(leases.tryAcquire(AnalysisVerificationRunCoordinator.LEASE_KEY, ttl)).thenReturn(Optional.of(lease));
        when(service.verifyDueItems(eq(100), any())).thenThrow(new IllegalStateException("database unavailable"));
        var metrics = new SimpleMeterRegistry();
        var coordinator = new AnalysisVerificationRunCoordinator(service, leases, ttl, scheduler, metrics);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> coordinator.run(100));
        verify(lease).close();
        verify(scheduled).cancel(false);
        assertEquals(1.0, metrics.get("agentinvest.analysis.verification.runs").tag("outcome", "FAILED").counter().count());
    }

}
