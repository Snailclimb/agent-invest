package com.agentinvest.analysis;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class AnalysisAdmissionRedisIntegrationTest {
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
    void concurrentRequestsNeverExceedMinuteLimitAndBothCountersExpire() throws Exception {
        List<String> keys = List.of("concurrent:minute", "concurrent:day");
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> calls = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 40; i++) {
                calls.add(executor.submit(() -> {
                    start.await();
                    return redis.execute(AnalysisAdmissionService.ADMIT_SCRIPT, keys, "10", "200");
                }));
            }
            start.countDown();
            List<Long> results = new ArrayList<>();
            for (Future<Long> call : calls) results.add(call.get());
            assertThat(results.stream().filter(result -> result == 1).count()).isEqualTo(10);
            assertThat(results.stream().filter(result -> result == 2).count()).isEqualTo(30);
        }
        assertThat(redis.opsForValue().multiGet(keys)).containsExactly("10", "10");
        assertThat(redis.getExpire(keys.get(0))).isBetween(1L, 70L);
        assertThat(redis.getExpire(keys.get(1))).isBetween(1L, 93600L);
    }

    @Test
    void dailyLimitSurvivesMinuteRolloverAndRejectedCallsDoNotConsumeQuota() {
        List<String> keys = List.of("daily:minute1", "daily:day");
        assertThat(redis.execute(AnalysisAdmissionService.ADMIT_SCRIPT, keys, "10", "1")).isEqualTo(1);
        assertThat(redis.execute(AnalysisAdmissionService.ADMIT_SCRIPT,
                List.of("daily:minute2", "daily:day"), "10", "1")).isEqualTo(3);
        assertThat(redis.opsForValue().get("daily:day")).isEqualTo("1");
        assertThat(redis.hasKey("daily:minute2")).isFalse();
    }

    @Test
    void preservesExistingCountersAndRefusesCorruptData() {
        List<String> keys = List.of("existing:minute", "existing:day");
        redis.opsForValue().set(keys.get(1), "199");
        assertThat(redis.execute(AnalysisAdmissionService.ADMIT_SCRIPT, keys, "10", "200")).isEqualTo(1);
        assertThat(redis.opsForValue().get(keys.get(1))).isEqualTo("200");
        redis.opsForValue().set(keys.get(1), "corrupt");
        assertThat(redis.execute(AnalysisAdmissionService.ADMIT_SCRIPT, keys, "10", "200")).isEqualTo(-1);
        assertThat(redis.opsForValue().get(keys.get(0))).isEqualTo("1");
    }
}
