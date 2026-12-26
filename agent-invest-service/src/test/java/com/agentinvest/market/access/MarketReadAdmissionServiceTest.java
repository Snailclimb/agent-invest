package com.agentinvest.market.access;

import com.agentinvest.common.exception.BusinessException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MarketReadAdmissionServiceTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final MarketReadAdmissionService service = new MarketReadAdmissionService(redis, metrics, 10);

    @Test
    void acceptsOnlyExplicitGrant() {
        when(redis.execute(any(), anyList(), anyString())).thenReturn(1L);
        assertThatCode(() -> service.admit(42L)).doesNotThrowAnyException();
        assertThat(metrics.counter("agentinvest.market.admission", "outcome", "accepted").count()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"2,429,limited", "-1,503,unavailable", "0,503,unavailable", "99,503,unavailable"})
    void rejectsLimitsAndUnexpectedResponses(long reply, int code, String outcome) {
        when(redis.execute(any(), anyList(), anyString())).thenReturn(reply);
        assertThatThrownBy(() -> service.admit(42L)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(code));
        assertThat(metrics.counter("agentinvest.market.admission", "outcome", outcome).count()).isEqualTo(1);
    }

    @Test
    void nullResponseFailsClosed() {
        assertThatThrownBy(() -> service.admit(42L)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(503));
    }

    @Test
    void redisFailureFailsClosed() {
        when(redis.execute(any(), anyList(), anyString())).thenThrow(new IllegalStateException("offline"));
        assertThatThrownBy(() -> service.admit(42L)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(503));
    }

    @Test
    void missingIdentityNeverReachesRedis() {
        assertThatThrownBy(() -> service.admit(null)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(401));
        verifyNoInteractions(redis);
    }

    @Test
    void refusesDisabledLimits() {
        assertThatIllegalArgumentException().isThrownBy(() -> new MarketReadAdmissionService(redis, metrics, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new MarketReadAdmissionService(redis, metrics, -1));
    }
}
