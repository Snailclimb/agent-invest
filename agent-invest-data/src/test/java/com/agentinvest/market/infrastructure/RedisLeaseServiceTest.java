package com.agentinvest.market.infrastructure;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisLeaseServiceTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    void releasesLeaseOnlyWithTheOwnerToken() {
        when(valueOperations.setIfAbsent(eq("lease:sentiment"), any(String.class), eq(Duration.ofSeconds(30))))
                .thenReturn(true);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);
        RedisLeaseService service = new RedisLeaseService(redisTemplate);

        Optional<RedisLeaseService.Lease> lease = service.tryAcquire("lease:sentiment", Duration.ofSeconds(30));

        assertThat(lease).isPresent();
        assertThat(lease.orElseThrow().ownerToken()).isNotBlank();
        assertThat(lease.orElseThrow().release()).isTrue();
        verify(redisTemplate).execute(
                any(RedisScript.class),
                eq(List.of("lease:sentiment")),
                eq(lease.orElseThrow().ownerToken()));
    }

    @Test
    void failsClosedWhenRedisIsUnavailable() {
        when(valueOperations.setIfAbsent(any(String.class), any(String.class), any(Duration.class)))
                .thenThrow(new IllegalStateException("redis down"));
        RedisLeaseService service = new RedisLeaseService(redisTemplate);

        Optional<RedisLeaseService.Lease> lease = service.tryAcquire("lease:news", Duration.ofSeconds(30));

        assertThat(lease).isEmpty();
    }
}
