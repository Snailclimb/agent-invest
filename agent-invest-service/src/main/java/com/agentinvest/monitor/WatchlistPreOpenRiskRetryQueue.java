package com.agentinvest.monitor;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 盘前风险扫描待补队列：按上海日期隔离的 Redis Set。
 * 登记时用 Lua 原子执行 SADD + EXPIRE，保证键始终带当日有限 TTL，不会残留成永久键。
 */
@Component
@RequiredArgsConstructor
public class WatchlistPreOpenRiskRetryQueue {

    private static final String PENDING_KEY_PREFIX = "monitor:watchlist:pre-open-risk-retry:";
    private static final String SLOT_KEY_PREFIX = "monitor:watchlist:pre-open-risk-retry-slot:";
    /** 名额只需覆盖单个用户的补跑耗时；跨节点重复补跑最终仍由 18 小时发送锁去重。 */
    static final Duration SLOT_TTL = Duration.ofMinutes(20);
    private static final RedisScript<Long> ENQUEUE_SCRIPT = new DefaultRedisScript<>("""
            redis.call('SADD', KEYS[1], ARGV[1])
            redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    /**
     * 登记到当日待补集合，并刷新为当日有限 TTL。
     */
    void enqueue(String userId, LocalDate scanDate, Duration ttl) {
        redisTemplate.execute(ENQUEUE_SCRIPT, List.of(pendingKey(scanDate)),
                userId, String.valueOf(ttl.toSeconds()));
    }

    Set<String> pendingUserIds(LocalDate scanDate) {
        Set<String> members = redisTemplate.opsForSet().members(pendingKey(scanDate));
        return members == null ? Set.of() : members;
    }

    void remove(String userId, LocalDate scanDate) {
        redisTemplate.opsForSet().remove(pendingKey(scanDate), userId);
    }

    /**
     * 每日每用户每时段只允许一个节点占用一次补跑尝试。
     */
    boolean tryAcquireSlot(String userId, LocalDate scanDate, int window) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(
                SLOT_KEY_PREFIX + scanDate + ":" + window + ":" + userId, "1", SLOT_TTL));
    }

    private static String pendingKey(LocalDate scanDate) {
        return PENDING_KEY_PREFIX + scanDate;
    }
}
