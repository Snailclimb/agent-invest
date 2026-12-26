package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertEventEntity;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(
        classes = AlertEventServicePostgresIntegrationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
class AlertEventServicePostgresIntegrationTest {

    private static final String USERNAME = "agentinvest";
    private static final String PASSWORD = "agentinvest";
    private static final String DATABASE = "agentinvest_test";

    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(
            DockerImageName.parse("postgres:16-alpine"))
            .withEnv("POSTGRES_USER", USERNAME)
            .withEnv("POSTGRES_PASSWORD", PASSWORD)
            .withEnv("POSTGRES_DB", DATABASE)
            .withExposedPorts(5432);

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://"
                + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + DATABASE);
        registry.add("spring.datasource.username", () -> USERNAME);
        registry.add("spring.datasource.password", () -> PASSWORD);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private AlertEventService alertEventService;

    private JdbcTemplate jdbcTemplate;

    @Autowired
    void setDataSource(DataSource dataSource) {
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void createSchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS alert_delivery_log");
        jdbcTemplate.execute("DROP TABLE IF EXISTS alert_event");
        jdbcTemplate.execute("""
                CREATE TABLE alert_event (
                    id BIGSERIAL PRIMARY KEY,
                    user_id BIGINT,
                    delivered BOOLEAN NOT NULL DEFAULT FALSE,
                    delivery_retryable BOOLEAN NOT NULL DEFAULT FALSE,
                    initial_delivery_pending BOOLEAN NOT NULL DEFAULT FALSE,
                    delivery_retry_count INT NOT NULL DEFAULT 0,
                    next_delivery_retry_at TIMESTAMP,
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE alert_delivery_log (
                    id BIGSERIAL PRIMARY KEY,
                    event_id BIGINT NOT NULL REFERENCES alert_event(id) ON DELETE CASCADE
                )
                """);
    }

    @Test
    void deleteOwnedEvent_executesOwnedDeleteAndCascadesDeliveryLogs() {
        Long eventId = jdbcTemplate.queryForObject("""
                INSERT INTO alert_event(user_id)
                VALUES (42)
                RETURNING id
                """, Long.class);
        jdbcTemplate.update(
                "INSERT INTO alert_delivery_log(event_id) VALUES (?)",
                eventId);

        alertEventService.deleteOwnedEvent(eventId, 42L);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM alert_event WHERE id = ?",
                Long.class,
                eventId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM alert_delivery_log WHERE event_id = ?",
                Long.class,
                eventId)).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void claimDeliveryAllowsOnlyOneWinnerForSamePostgresSnapshot(boolean firstAttempt) throws Exception {
        Long eventId = jdbcTemplate.queryForObject("""
                INSERT INTO alert_event(delivered, delivery_retryable, delivery_retry_count, initial_delivery_pending)
                VALUES (FALSE, TRUE, 0, ?)
                RETURNING id
                """, Long.class, firstAttempt);
        AlertEventEntity firstSnapshot = retrySnapshot(eventId);
        AlertEventEntity secondSnapshot = retrySnapshot(eventId);
        firstSnapshot.setInitialDeliveryPending(firstAttempt);
        secondSnapshot.setInitialDeliveryPending(firstAttempt);
        LocalDateTime leaseUntil = LocalDateTime.of(2025, 5, 7, 10, 5);
        CountDownLatch start = new CountDownLatch(1);

        List<Boolean> claimed;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Boolean> first = executor.submit(() -> {
                start.await();
                return alertEventService.claimDeliveryRetry(firstSnapshot, leaseUntil, 3);
            });
            Future<Boolean> second = executor.submit(() -> {
                start.await();
                return alertEventService.claimDeliveryRetry(secondSnapshot, leaseUntil, 3);
            });
            start.countDown();
            claimed = List.of(first.get(), second.get());
        }

        assertThat(claimed).containsExactlyInAnyOrder(true, false);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT delivery_retry_count FROM alert_event WHERE id = ?",
                Integer.class,
                eventId)).isEqualTo(firstAttempt ? 0 : 1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT next_delivery_retry_at FROM alert_event WHERE id = ?",
                LocalDateTime.class,
                eventId)).isEqualTo(leaseUntil);
    }

    private AlertEventEntity retrySnapshot(Long eventId) {
        AlertEventEntity event = new AlertEventEntity();
        event.setId(eventId);
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        event.setDeliveryRetryCount(0);
        event.setNextDeliveryRetryAt(null);
        return event;
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @MapperScan("com.agentinvest.alert.mapper")
    @Import(AlertEventService.class)
    static class TestApplication {
    }
}
