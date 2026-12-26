package com.agentinvest.market.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 Redis 的 owner-token 短租约。Redis 故障时获取租约失败，调用方应返回旧值或跳过任务。
 */
@Slf4j
@Service
public class RedisLeaseService {

    private static final RedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);
    private static final RedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisLeaseService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 尝试立即获取租约，不等待其他实例释放。
     *
     * @param key Redis 租约键
     * @param ttl 租约有效期
     * @return 获得的租约；Redis 不可用或已被占用时为空
     */
    public Optional<Lease> tryAcquire(String key, Duration ttl) {
        validateArguments(key, ttl);
        String ownerToken = UUID.randomUUID().toString();
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, ownerToken, ttl);
            if (!Boolean.TRUE.equals(acquired)) {
                return Optional.empty();
            }
            return Optional.of(new Lease(this, key, ownerToken));
        } catch (RuntimeException ex) {
            log.warn("redis_lease_acquire_failed key={} message={}", key, ex.getMessage(), ex);
            return Optional.empty();
        }
    }

    private void validateArguments(String key, Duration ttl) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("lease key must not be blank");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("lease ttl must be positive");
        }
    }

    private boolean release(String key, String ownerToken) {
        try {
            Long released = redisTemplate.execute(RELEASE_SCRIPT, List.of(key), ownerToken);
            return Long.valueOf(1L).equals(released);
        } catch (RuntimeException ex) {
            log.warn("redis_lease_release_failed key={} message={}", key, ex.getMessage(), ex);
            return false;
        }
    }

    private boolean renew(String key, String ownerToken, Duration ttl) {
        validateArguments(key, ttl);
        try {
            Long renewed = redisTemplate.execute(
                    RENEW_SCRIPT,
                    List.of(key),
                    ownerToken,
                    Long.toString(ttl.toMillis()));
            return Long.valueOf(1L).equals(renewed);
        } catch (RuntimeException ex) {
            log.warn("redis_lease_renew_failed key={} message={}", key, ex.getMessage(), ex);
            return false;
        }
    }

    /**
     * 已获取的租约。释放和续租都通过 owner token 校验，避免误删其他实例后续取得的租约。
     */
    public static final class Lease implements AutoCloseable {

        private final RedisLeaseService service;
        private final String key;
        private final String ownerToken;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private Lease(RedisLeaseService service, String key, String ownerToken) {
            this.service = service;
            this.key = key;
            this.ownerToken = ownerToken;
        }

        public String ownerToken() {
            return ownerToken;
        }

        public boolean renew(Duration ttl) {
            return !closed.get() && service.renew(key, ownerToken, ttl);
        }

        public boolean release() {
            return closed.compareAndSet(false, true) && service.release(key, ownerToken);
        }

        @Override
        public void close() {
            release();
        }
    }
}
