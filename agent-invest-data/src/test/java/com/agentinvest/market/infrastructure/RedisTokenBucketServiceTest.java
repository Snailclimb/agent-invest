package com.agentinvest.market.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class RedisTokenBucketServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void grantsOnlyWhenRedisScriptReturnsOne() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(List.of(1L, 0L), List.of(0L, 500L));
        RedisTokenBucketService service = new RedisTokenBucketService(redisTemplate);

        assertThat(service.tryAcquire("tencent", Duration.ofMillis(500), 2)).isTrue();
        assertThat(service.tryAcquire("tencent", Duration.ofMillis(500), 2)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsClosedWhenRedisIsUnavailable() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any()))
                .thenThrow(new IllegalStateException("redis down"));
        RedisTokenBucketService service = new RedisTokenBucketService(redisTemplate);

        assertThat(service.tryAcquire("cls", Duration.ofSeconds(5), 1)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void propagatesNestedProviderRateLimitToTheSharedCooldownKey() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(30_000L);
        RedisTokenBucketService service = new RedisTokenBucketService(redisTemplate);

        boolean suspended = service.suspendIfRateLimited(
                "tencent",
                new IllegalStateException(new ProviderRateLimitException(Duration.ofSeconds(30))));

        assertThat(suspended).isTrue();
        verify(redisTemplate).execute(
                any(RedisScript.class),
                org.mockito.ArgumentMatchers.eq(
                        List.of("market:upstream:budget:tencent:cooldown")),
                org.mockito.ArgumentMatchers.eq("30000"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void distinguishesCooldownAndRedisFailureAndPreservesLegacyBaiduCooldown() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any()))
                .thenReturn(List.of(2L, 30_000L))
                .thenThrow(new IllegalStateException("offline"));
        var service = new RedisTokenBucketService(redis);
        var decision = service.acquire("baidu", Duration.ofSeconds(5), 1);
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.reason()).isEqualTo("upstream_cooldown");
        assertThat(decision.retryAt()).isAfter(java.time.Instant.now().plusSeconds(25));
        verify(redis).execute(any(RedisScript.class), org.mockito.ArgumentMatchers.eq(List.of(
                "market:upstream:budget:baidu", "market:upstream:budget:baidu:cooldown",
                "market:upstream:budget:other:cooldown")), any(), any());
        assertThat(service.acquire("baidu", Duration.ofSeconds(5), 1).reason())
                .isEqualTo("coordination_unavailable");
    }

    private static class ProviderRateLimitException extends RuntimeException {

        private final Duration retryAfter;

        private ProviderRateLimitException(Duration retryAfter) {
            this.retryAfter = retryAfter;
        }

        public Duration getRetryAfter() {
            return retryAfter;
        }
    }
}
