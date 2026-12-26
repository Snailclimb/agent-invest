package com.agentinvest.alert;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class AlertBaselineRedisIntegrationTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);
    private static LettuceConnectionFactory connection;
    private static StringRedisTemplate redis;

    @BeforeAll
    static void connect() {
        connection = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connection.afterPropertiesSet();
        redis = new StringRedisTemplate(connection);
    }

    @AfterAll
    static void disconnect() {
        if (connection != null) connection.destroy();
    }

    @Test
    void alternatingWorkersUseTheLastAcceptedSample() {
        var a = new AlertBaselineStore(redis);
        var b = new AlertBaselineStore(redis);
        assertThat(a.price("600000", 10, 10, new BigDecimal("9.9")).previous()).isNull();
        var crossing = b.price("600000", 20, 20, new BigDecimal("10.1"));
        assertThat(crossing.accepted()).isTrue();
        assertThat(crossing.previous()).isEqualByComparingTo("9.9");
        assertThat(a.price("600000", 30, 15, BigDecimal.ONE).accepted()).isFalse();
        assertThat(a.price("600000", 19, 22, BigDecimal.ONE).accepted()).isFalse();
        assertThat(a.price("600000", 40, 30, BigDecimal.TEN).previous()).isEqualByComparingTo("10.1");
        var sample = new IndicatorSnapshot(BigDecimal.TEN, BigDecimal.ONE, null, null, null, null,
                null, null, null, null, null, null);
        var date = LocalDate.of(2026, 12, 1);
        assertThat(b.indicators("600000", 10, date, 10, sample).previous()).isNull();
        assertThat(a.indicators("600000", 11, date.minusDays(1), 12, sample).accepted()).isFalse();
        assertThat(a.indicators("600000", 12, date, 14, sample).previous()).isEqualTo(sample);
        assertThat(b.indicators("600000", 13, date, 0, sample).previous()).isEqualTo(sample);
        assertThat(a.indicators("600000", 14, date, 13, sample).accepted()).isFalse();
    }
}
