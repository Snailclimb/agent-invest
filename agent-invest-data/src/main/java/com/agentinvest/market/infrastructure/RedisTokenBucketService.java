package com.agentinvest.market.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Redis 集群共享 token bucket。Redis 不可用时 fail-closed，避免多实例绕过上游预算。
 */
@Slf4j
@Service
public class RedisTokenBucketService {

    private static final String KEY_PREFIX = "market:upstream:budget:";
    private static final Pattern PROVIDER_PATTERN = Pattern.compile("[a-z0-9_-]{1,40}");
    private static final RedisScript<List> ACQUIRE_SCRIPT = new DefaultRedisScript<>("""
            -- Preserve the old Baidu/other cooldown during the provider-key migration.
            local cooldown = math.max(redis.call('PTTL', KEYS[2]), redis.call('PTTL', KEYS[3]))
            if cooldown > 0 then
              return {2, cooldown}
            end
            local now = redis.call('TIME')
            local now_ms = (now[1] * 1000) + math.floor(now[2] / 1000)
            local interval_ms = tonumber(ARGV[1])
            local burst = tonumber(ARGV[2])
            local state = redis.call('HMGET', KEYS[1], 'tokens', 'updated_at')
            local tokens = tonumber(state[1]) or burst
            local updated_at = tonumber(state[2]) or now_ms
            local elapsed = math.max(0, now_ms - updated_at)
            tokens = math.min(burst, tokens + (elapsed / interval_ms))
            local granted = 0
            if tokens >= 1 then
              tokens = tokens - 1
              granted = 1
            end
            redis.call('HSET', KEYS[1], 'tokens', tokens, 'updated_at', now_ms)
            redis.call('PEXPIRE', KEYS[1], math.ceil(interval_ms * burst * 2))
            if granted == 1 then return {1, 0} end
            return {0, math.max(1, math.ceil((1 - tokens) * interval_ms))}
            """, List.class);
    private static final RedisScript<Long> SUSPEND_SCRIPT = new DefaultRedisScript<>("""
            local requested = tonumber(ARGV[1])
            local current = redis.call('PTTL', KEYS[1])
            if current < requested then
              redis.call('PSETEX', KEYS[1], requested, '1')
              return requested
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private MeterRegistry meterRegistry;

    public RedisTokenBucketService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Autowired(required = false)
    void setMeterRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    /**
     * 立即尝试消耗一个 provider token，不在请求线程等待。
     *
     * @param provider 固定供应商标识
     * @param refillPeriod 每个 token 的补充周期
     * @param burst 桶容量
     * @return 是否获得 token
     */
    public boolean tryAcquire(String provider, Duration refillPeriod, int burst) {
        return acquire(provider, refillPeriod, burst).allowed();
    }

    /** Atomic decision, including wait time; Redis failures remain fail-closed. */
    public Admission acquire(String provider, Duration refillPeriod, int burst) {
        String normalizedProvider = validate(provider, refillPeriod, burst);
        try {
            List<?> result = redisTemplate.execute(
                    ACQUIRE_SCRIPT,
                    List.of(KEY_PREFIX + normalizedProvider,
                            KEY_PREFIX + normalizedProvider + ":cooldown",
                            KEY_PREFIX + ("baidu".equals(normalizedProvider) ? "other" : normalizedProvider) + ":cooldown"),
                    Long.toString(refillPeriod.toMillis()), Integer.toString(burst));
            if (result == null || result.size() != 2) {
                recordBudget(normalizedProvider, "redis_failure");
                return new Admission(false, "coordination_unavailable", null);
            }
            int status = ((Number) result.getFirst()).intValue();
            if (status != 0 && status != 1 && status != 2) throw new IllegalStateException("Invalid admission status");
            boolean allowed = status == 1;
            String reason = allowed ? null : status == 2 ? "upstream_cooldown" : "local_rate_limit";
            recordBudget(normalizedProvider, allowed ? "granted" : reason);
            return new Admission(allowed, reason, allowed ? null
                    : java.time.Instant.now().plusMillis(Math.max(1L, ((Number) result.get(1)).longValue())));
        } catch (RuntimeException ex) {
            recordBudget(normalizedProvider, "redis_failure");
            log.warn("redis_upstream_budget_failed provider={} message={}", normalizedProvider, ex.getMessage(), ex);
            return new Admission(false, "coordination_unavailable", null);
        }
    }

    public record Admission(boolean allowed, String reason, java.time.Instant retryAt) {}

    /** 延长 provider 的集群冷却，不会缩短现有更长冷却。 */
    public void suspend(String provider, Duration duration) {
        String normalizedProvider = validate(provider, duration, 1);
        try {
            redisTemplate.execute(
                    SUSPEND_SCRIPT,
                    List.of(KEY_PREFIX + normalizedProvider + ":cooldown"),
                    Long.toString(duration.toMillis()));
            recordBudget(normalizedProvider, "suspended");
        } catch (RuntimeException ex) {
            log.warn("redis_upstream_suspend_failed provider={} message={}",
                    normalizedProvider, ex.getMessage(), ex);
        }
    }

    private void recordBudget(String provider, String outcome) {
        if (meterRegistry != null) {
            meterRegistry.counter(
                    "agentinvest.market.upstream.budget",
                    "provider", provider,
                    "outcome", outcome).increment();
        }
    }

    /** 沿异常 cause 链识别 crawler ProviderRateLimitException 并同步集群冷却。 */
    public boolean suspendIfRateLimited(String provider, Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if ("ProviderRateLimitException".equals(current.getClass().getSimpleName())) {
                Duration retryAfter = readRetryAfter(current);
                suspend(provider, retryAfter == null ? Duration.ofMinutes(5) : retryAfter);
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private Duration readRetryAfter(Throwable exception) {
        try {
            Method method = exception.getClass().getDeclaredMethod("getRetryAfter");
            method.setAccessible(true);
            Object value = method.invoke(exception);
            return value instanceof Duration duration ? duration : null;
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException ex) {
            return null;
        }
    }

    private String validate(String provider, Duration refillPeriod, int burst) {
        String normalized = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        if (!PROVIDER_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("provider must be a fixed lowercase identifier");
        }
        if (refillPeriod == null || refillPeriod.isNegative() || refillPeriod.isZero()) {
            throw new IllegalArgumentException("refill period must be positive");
        }
        if (burst <= 0 || burst > 100) {
            throw new IllegalArgumentException("burst must be between 1 and 100");
        }
        return normalized;
    }
}
