package com.agentinvest.monitor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WatchlistPreOpenRiskRetryQueueTest {

    private static final LocalDate SCAN_DATE = LocalDate.of(2026, 12, 18);
    private static final String PENDING_KEY = "monitor:watchlist:pre-open-risk-retry:" + SCAN_DATE;
    private static final String SLOT_KEY_PREFIX = "monitor:watchlist:pre-open-risk-retry-slot:" + SCAN_DATE + ":";

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private SetOperations<String, String> setOperations;

    @Captor
    private ArgumentCaptor<RedisScript<Long>> scriptCaptor;

    private WatchlistPreOpenRiskRetryQueue queue;

    @BeforeEach
    void setUp() {
        queue = new WatchlistPreOpenRiskRetryQueue(redisTemplate);
    }

    @Test
    @DisplayName("retry queue enqueues with an atomic SADD + EXPIRE on the date scoped set")
    void enqueue_runsAtomicSaddAndExpire() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(1L);

        queue.enqueue("7", SCAN_DATE, Duration.ofHours(16));

        verify(redisTemplate).execute(scriptCaptor.capture(), eq(List.of(PENDING_KEY)), eq("7"), eq("57600"));
        assertThat(scriptCaptor.getValue().getScriptAsString())
                .contains("redis.call('SADD', KEYS[1], ARGV[1])")
                .contains("redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))");
    }

    @Test
    @DisplayName("retry queue reads and removes pending users on the date scoped set")
    void pendingUserIdsAndRemove_useDateScopedSet() {
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        when(setOperations.members(PENDING_KEY)).thenReturn(Set.of("7", "9"));

        assertThat(queue.pendingUserIds(SCAN_DATE)).containsExactlyInAnyOrder("7", "9");

        queue.remove("7", SCAN_DATE);
        verify(setOperations).remove(PENDING_KEY, "7");
    }

    @Test
    @DisplayName("retry queue claims one attempt per user and window with SET NX")
    void tryAcquireSlot_usesSetNxWithTtlPerUserAndWindow() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(SLOT_KEY_PREFIX + "1:7", "1", WatchlistPreOpenRiskRetryQueue.SLOT_TTL))
                .thenReturn(true, false);

        assertThat(queue.tryAcquireSlot("7", SCAN_DATE, 1)).isTrue();
        assertThat(queue.tryAcquireSlot("7", SCAN_DATE, 1)).isFalse();
        verify(valueOperations, never()).setIfAbsent(eq(SLOT_KEY_PREFIX + "2:7"), any(), any(Duration.class));
    }
}
