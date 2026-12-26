package com.agentinvest.market.infrastructure;

import org.junit.jupiter.api.Test;
import com.stock.crawler.util.RequestDeadline;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

class RedisProviderConcurrencyServiceTest {

    @Test
    void expiredSlowSlotDoesNotStartAnotherRedisAcquisition() {
        var leases = mock(RedisLeaseService.class);
        var deadline = RequestDeadline.after(Duration.ofMillis(100));
        when(leases.tryAcquire("market:upstream:concurrency:tencent:0", Duration.ofSeconds(10)))
                .thenAnswer(call -> {
                    TimeUnit.NANOSECONDS.sleep(deadline.remainingNanos() + TimeUnit.MILLISECONDS.toNanos(5));
                    return Optional.empty();
                });
        var service = new RedisProviderConcurrencyService(leases);
        assertThat(service.tryAcquire("tencent", 2, Duration.ofSeconds(10), deadline)).isEmpty();
        verify(leases, never()).tryAcquire("market:upstream:concurrency:tencent:1", Duration.ofSeconds(10));
    }

    @Test
    void lateLeaseKeepsOwnerTokenSoCallerCanReleaseIt() {
        var leases = mock(RedisLeaseService.class);
        var lease = mock(RedisLeaseService.Lease.class);
        var deadline = RequestDeadline.after(Duration.ofMillis(100));
        when(leases.tryAcquire("market:upstream:concurrency:tencent:0", Duration.ofSeconds(10)))
                .thenAnswer(call -> {
                    TimeUnit.NANOSECONDS.sleep(deadline.remainingNanos() + TimeUnit.MILLISECONDS.toNanos(5));
                    return Optional.of(lease);
                });
        var service = new RedisProviderConcurrencyService(leases);
        try (var permit = service.tryAcquire("tencent", 2, Duration.ofSeconds(10), deadline).orElseThrow()) {
            assertThat(deadline.expired()).isTrue();
        }
        verify(lease).close();
        verify(leases, never()).tryAcquire("market:upstream:concurrency:tencent:1", Duration.ofSeconds(10));
    }

    @Test
    void acquiresTheFirstAvailableOwnerTokenSlotAndReleasesIt() {
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire(
                "market:upstream:concurrency:tencent:0", Duration.ofSeconds(10)))
                .thenReturn(Optional.empty());
        when(leaseService.tryAcquire(
                "market:upstream:concurrency:tencent:1", Duration.ofSeconds(10)))
                .thenReturn(Optional.of(lease));
        RedisProviderConcurrencyService service =
                new RedisProviderConcurrencyService(leaseService);

        Optional<RedisProviderConcurrencyService.Permit> permit =
                service.tryAcquire("tencent", 2, Duration.ofSeconds(10));

        assertThat(permit).isPresent();
        permit.orElseThrow().close();
        verify(lease).close();
    }

    @Test
    void immediatelyRejectsWhenEveryProviderSlotIsOccupied() {
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        when(leaseService.tryAcquire(
                "market:upstream:concurrency:cls:0", Duration.ofSeconds(10)))
                .thenReturn(Optional.empty());
        RedisProviderConcurrencyService service =
                new RedisProviderConcurrencyService(leaseService);

        assertThat(service.tryAcquire("cls", 1, Duration.ofSeconds(10))).isEmpty();
    }
}
