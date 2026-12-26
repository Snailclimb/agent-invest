package com.agentinvest.market.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import com.stock.crawler.util.RequestDeadline;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 基于 owner-token Redis 槽位租约的 provider 集群最大并发控制。
 */
@Service
public class RedisProviderConcurrencyService {

    private static final String KEY_PREFIX = "market:upstream:concurrency:";
    private static final Pattern PROVIDER_PATTERN = Pattern.compile("[a-z0-9_-]{1,40}");

    private final RedisLeaseService leaseService;
    private MeterRegistry meterRegistry;

    public RedisProviderConcurrencyService(RedisLeaseService leaseService) {
        this.leaseService = leaseService;
    }

    @Autowired(required = false)
    void setMeterRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    /**
     * 立即尝试获取一个并发槽位，不等待其他调用释放。
     */
    public Optional<Permit> tryAcquire(
            String provider, int maxConcurrency, Duration ttl) {
        return tryAcquire(provider, maxConcurrency, ttl, null);
    }

    /**
     * 在共享抓取期限内逐槽申请；已发出的 Redis 命令仍由客户端超时控制。
     * 迟到取得的槽位仍交还调用者，由调用者检查期限并 close，不能丢弃 owner token。
     */
    public Optional<Permit> tryAcquire(
            String provider, int maxConcurrency, Duration ttl, RequestDeadline deadline) {
        String normalized = validate(provider, maxConcurrency, ttl);
        for (int slot = 0; slot < maxConcurrency; slot++) {
            if (Thread.currentThread().isInterrupted() || (deadline != null && deadline.expired())) {
                record(normalized, "cancelled");
                return Optional.empty();
            }
            Optional<RedisLeaseService.Lease> lease = leaseService.tryAcquire(
                    KEY_PREFIX + normalized + ':' + slot, ttl);
            if (lease.isPresent()) {
                record(normalized, "granted");
                return Optional.of(new Permit(lease.orElseThrow()));
            }
        }
        record(normalized, "rejected");
        return Optional.empty();
    }

    private void record(String provider, String outcome) {
        if (meterRegistry != null) {
            meterRegistry.counter(
                    "agentinvest.market.upstream.concurrency",
                    "provider", provider,
                    "outcome", outcome).increment();
        }
    }

    private String validate(String provider, int maxConcurrency, Duration ttl) {
        String normalized = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        if (!PROVIDER_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("provider must be a fixed lowercase identifier");
        }
        if (maxConcurrency <= 0 || maxConcurrency > 10) {
            throw new IllegalArgumentException("max concurrency must be between 1 and 10");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("concurrency permit ttl must be positive");
        }
        return normalized;
    }

    public static final class Permit implements AutoCloseable {

        private final RedisLeaseService.Lease lease;

        private Permit(RedisLeaseService.Lease lease) {
            this.lease = lease;
        }

        @Override
        public void close() {
            lease.close();
        }
    }
}
