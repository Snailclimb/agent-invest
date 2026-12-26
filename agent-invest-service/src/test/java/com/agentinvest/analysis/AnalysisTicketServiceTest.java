package com.agentinvest.analysis;
import com.agentinvest.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Duration;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;
class AnalysisTicketServiceTest {
    @Test void redisFailureIsClosedByDefaultAndSingleInstanceFallbackIsExplicit() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class, RETURNS_DEEP_STUBS);
        var values = redis.opsForValue();
        doThrow(new IllegalStateException("offline")).when(values).set(anyString(), any(), any(Duration.class));
        var tickets = new AnalysisTicketService(redis);
        assertThatThrownBy(() -> tickets.saveTicket("token", "session", Duration.ofSeconds(30))).isInstanceOf(BusinessException.class);
        ReflectionTestUtils.setField(tickets, "localFallbackEnabled", true);
        tickets.saveTicket("token", "session", Duration.ofSeconds(30));
        assertThat(tickets.consumeTicket("token", "wrong")).isFalse();
        assertThat(tickets.consumeTicket("token", "session")).isTrue();
        assertThat(tickets.consumeTicket("token", "session")).isFalse();
    }
}
