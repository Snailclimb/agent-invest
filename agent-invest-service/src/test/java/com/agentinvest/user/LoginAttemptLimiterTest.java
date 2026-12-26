package com.agentinvest.user;
import com.agentinvest.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;
class LoginAttemptLimiterTest {
    @Test void blocksEleventhAttemptAndFailsClosedWithoutRedis() {
        var redis = mock(StringRedisTemplate.class);
        var limiter = new LoginAttemptLimiter(redis);
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList())).thenReturn(10L, 11L);
        assertThatCode(() -> limiter.check("alice")).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.check("alice")).isInstanceOf(BusinessException.class).hasMessageContaining("频繁");
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList())).thenThrow(new IllegalStateException());
        assertThatThrownBy(() -> limiter.check("alice")).isInstanceOf(BusinessException.class).hasMessageContaining("暂不可用");
    }
    @Test void successClearsOnlyAccountKeyWithoutExposingUsername() {
        var redis = mock(StringRedisTemplate.class);
        new LoginAttemptLimiter(redis).clear("Alice");
        verify(redis).delete(argThat((String key) -> key.startsWith("auth:login-attempt:") && !key.contains("Alice")));
    }
}
