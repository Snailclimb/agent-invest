package com.agentinvest.market.access;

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
class MarketReadAdmissionRedisIntegrationTest {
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
    void concurrentRequestsShareOneExpiringWindow() throws Exception {
        List<String> keys = List.of("market:concurrent");
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> calls = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 40; i++) {
                calls.add(executor.submit(() -> {
                    start.await();
                    return redis.execute(MarketReadAdmissionService.ADMIT_SCRIPT, keys, "10");
                }));
            }
            start.countDown();
            List<Long> results = new ArrayList<>();
            for (Future<Long> call : calls) results.add(call.get());
            assertThat(results.stream().filter(result -> result == 1).count()).isEqualTo(10);
            assertThat(results.stream().filter(result -> result == 2).count()).isEqualTo(30);
        }
        assertThat(redis.opsForValue().get(keys.getFirst())).isEqualTo("10");
        assertThat(redis.getExpire(keys.getFirst())).isBetween(1L, 60L);
    }

    @Test
    void rejectsCorruptAndNonExpiringCounters() {
        for (String value : List.of("corrupt", "-1", "0", "1.5")) {
            redis.opsForValue().set("market:corrupt", value, java.time.Duration.ofSeconds(15));
            assertThat(redis.execute(MarketReadAdmissionService.ADMIT_SCRIPT,
                    List.of("market:corrupt"), "10")).isEqualTo(-1);
            assertThat(redis.opsForValue().get("market:corrupt")).isEqualTo(value);
        }
    }

    @Test
    void rejectsOtherwiseValidCounterWithoutExpiry() {
        redis.opsForValue().set("market:no-expiry", "2");
        assertThat(redis.execute(MarketReadAdmissionService.ADMIT_SCRIPT,
                List.of("market:no-expiry"), "10")).isEqualTo(-1);
    }

    @Test
    void usersAreIndependentAndRejectionsDoNotExtendWindow() {
        List<String> keys = List.of("market:window");
        redis.opsForValue().set(keys.getFirst(), "1", java.time.Duration.ofSeconds(15));
        assertThat(redis.execute(MarketReadAdmissionService.ADMIT_SCRIPT, keys, "2")).isEqualTo(1);
        assertThat(redis.execute(MarketReadAdmissionService.ADMIT_SCRIPT, keys, "2")).isEqualTo(2);
        assertThat(redis.getExpire(keys.getFirst())).isBetween(1L, 15L);
        assertThat(redis.execute(MarketReadAdmissionService.ADMIT_SCRIPT,
                List.of("market:other"), "2")).isEqualTo(1);
        redis.expire(keys.getFirst(), java.time.Duration.ZERO);
        assertThat(redis.execute(MarketReadAdmissionService.ADMIT_SCRIPT, keys, "2")).isEqualTo(1);
        assertThat(redis.getExpire(keys.getFirst())).isBetween(1L, 60L);
    }
}
