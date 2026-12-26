package com.agentinvest.analysis.verification;

import com.agentinvest.market.infrastructure.RedisLeaseService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Testcontainers
class VerificationLeaseRedisIntegrationTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Test
    void expiredOwnerStopsAndCannotRenewOrReleaseReplacementLease() {
        var factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        factory.start();
        var redis = new StringRedisTemplate(factory);
        var leases = new RedisLeaseService(redis);
        var service = mock(AnalysisVerificationService.class);
        var scheduler = mock(ScheduledExecutorService.class);
        AtomicReference<Runnable> renewal = new AtomicReference<>();
        AtomicReference<RedisLeaseService.Lease> replacement = new AtomicReference<>();
        doAnswer(inv -> { renewal.set(inv.getArgument(0)); return mock(ScheduledFuture.class); })
                .when(scheduler).scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any());
        when(service.verifyDueItems(eq(100), any())).thenAnswer(inv -> {
            VerificationRunControl control = inv.getArgument(1);
            // 人为暂停续租调度，等待 Redis 中的租约真实到期。
            await().atMost(Duration.ofSeconds(5)).until(() -> !Boolean.TRUE.equals(redis.hasKey(AnalysisVerificationRunCoordinator.LEASE_KEY)));
            replacement.set(leases.tryAcquire(AnalysisVerificationRunCoordinator.LEASE_KEY, Duration.ofSeconds(30)).orElseThrow());
            renewal.get().run();
            assertThat(control.isActive()).isFalse();
            return new AnalysisVerificationService.BatchResult(0, 0);
        });
        var coordinator = new AnalysisVerificationRunCoordinator(service, leases, Duration.ofMillis(150),
                scheduler, new SimpleMeterRegistry());
        try {
            assertThat(coordinator.run(100).outcome()).isEqualTo(AnalysisVerificationRunCoordinator.RunOutcome.LEASE_LOST);
            // 协调器 finally 释放旧 owner 后，新 owner 的租约仍在且能续租。
            assertThat(redis.opsForValue().get(AnalysisVerificationRunCoordinator.LEASE_KEY)).isEqualTo(replacement.get().ownerToken());
            assertThat(replacement.get().renew(Duration.ofSeconds(30))).isTrue();
        } finally {
            if (replacement.get() != null) replacement.get().close();
            factory.destroy();
        }
    }
}
