package com.agentinvest.alert;

import com.agentinvest.alert.AlertRuleManagementService.AlertRuleCommand;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.config.MyBatisMetaObjectHandler;
import java.math.BigDecimal;
import java.time.Clock;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Autowired
    private AlertRuleManagementService management;

    @Autowired
    private AlertTriggerService triggers;

    private JdbcTemplate jdbcTemplate;

    @Autowired
    void setDataSource(DataSource dataSource) {
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void createSchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS alert_delivery_log");
        jdbcTemplate.execute("DROP TABLE IF EXISTS alert_event");
        jdbcTemplate.execute("DROP TABLE IF EXISTS alert_rule");
        jdbcTemplate.execute("""
                CREATE TABLE alert_rule (
                    id BIGSERIAL PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    stock_code VARCHAR(20) NOT NULL,
                    stock_name VARCHAR(80),
                    rule_type VARCHAR(30) NOT NULL,
                    condition_type VARCHAR(30) NOT NULL,
                    target_value NUMERIC(18,6),
                    enabled BOOLEAN NOT NULL DEFAULT TRUE,
                    triggered BOOLEAN NOT NULL DEFAULT FALSE,
                    triggered_at TIMESTAMP,
                    triggered_value NUMERIC(18,6),
                    repeatable BOOLEAN NOT NULL DEFAULT FALSE,
                    cooldown_minutes INT NOT NULL DEFAULT 30,
                    remark VARCHAR(255),
                    expire_at TIMESTAMP,
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE alert_event (
                    id BIGSERIAL PRIMARY KEY,
                    rule_id BIGINT REFERENCES alert_rule(id),
                    user_id BIGINT,
                    stock_code VARCHAR(20),
                    stock_name VARCHAR(80),
                    rule_type VARCHAR(30),
                    title VARCHAR(120),
                    message TEXT,
                    current_value NUMERIC(18,6),
                    threshold_value NUMERIC(18,6),
                    severity VARCHAR(20),
                    delivered_at TIMESTAMP,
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
    void changingThresholdRejectsAnAlreadyEvaluatedTriggerAndAllowsFreshEvaluation() {
        Long id = management.create(42L, above(100)).getId();
        AlertRuleEntity snapshot = management.requireOwned(42L, id);
        BigDecimal price = BigDecimal.valueOf(101);
        assertThat(PriceTriggerEvaluator.shouldTrigger(snapshot, price, null, null, null)).isTrue();

        management.update(42L, id, above(110));

        assertThat(triggers.createTriggeredEvent(snapshot, price, "旧阈值", "旧判断", "MEDIUM")).isEmpty();
        assertThat(alertEventService.count()).isZero();
        AlertRuleEntity current = management.requireOwned(42L, id);
        assertThat(current.getTriggered()).isFalse();
        assertThat(current.getTriggeredAt()).isNull();
        assertThat(PriceTriggerEvaluator.shouldTrigger(current, price, null, null, null)).isFalse();

        BigDecimal newPrice = BigDecimal.valueOf(111);
        assertThat(PriceTriggerEvaluator.shouldTrigger(current, newPrice, null, null, null)).isTrue();
        assertThat(triggers.createTriggeredEvent(current, newPrice, "新阈值", "新判断", "MEDIUM")).isPresent();
        assertThat(alertEventService.list()).singleElement().satisfies(event -> {
            assertThat(event.getRuleId()).isEqualTo(id);
            assertThat(event.getThresholdValue()).isEqualByComparingTo("110");
            assertThat(event.getCurrentValue()).isEqualByComparingTo("111");
        });
    }

    @Test
    void clearingTechnicalThresholdRestoresTheDefaultAndInvalidatesTheOldDecision() {
        Long id = management.create(42L, new AlertRuleCommand("600519", "贵州茅台", "TECHNICAL",
                "RSI_OVERBOUGHT", BigDecimal.valueOf(60), true, false, 30, null, null)).getId();
        AlertRuleEntity snapshot = management.requireOwned(42L, id);
        management.update(42L, id, new AlertRuleCommand("600519", "贵州茅台", "TECHNICAL",
                "RSI_OVERBOUGHT", null, true, false, 30, null, null));

        AlertRuleEntity current = management.requireOwned(42L, id);
        assertThat(current.getTargetValue()).isNull();
        assertThat(TechnicalTriggerEvaluator.resolveThreshold(current)).isEqualTo(70D);
        assertThat(triggers.createTriggeredEvent(snapshot, BigDecimal.valueOf(65), "RSI", "旧判断", "MEDIUM"))
                .isEmpty();
        assertThat(alertEventService.count()).isZero();
    }

    @Test
    void togglingAndResettingInvalidateDecisionsMadeBeforeTheChange() {
        Long id = management.create(42L, above(100)).getId();
        AlertRuleEntity beforeToggle = management.requireOwned(42L, id);
        management.toggle(42L, id, false);
        management.toggle(42L, id, true);
        BigDecimal price = BigDecimal.valueOf(101);
        assertThat(triggers.createTriggeredEvent(beforeToggle, price, "开关前", "旧判断", "MEDIUM")).isEmpty();

        AlertRuleEntity beforeReset = management.requireOwned(42L, id);
        management.reset(42L, id);
        assertThat(triggers.createTriggeredEvent(beforeReset, price, "重置前", "旧判断", "MEDIUM")).isEmpty();
        assertThat(alertEventService.count()).isZero();
        AlertRuleEntity current = management.requireOwned(42L, id);
        assertThat(triggers.createTriggeredEvent(current, price, "重置后", "新判断", "MEDIUM")).isPresent();
    }

    @Test
    void versionsKeepAdvancingEvenWhenTheStoredTimeIsAheadOfTheWriter() {
        Long id = management.create(42L, above(100)).getId();
        LocalDateTime future = LocalDateTime.of(2099, 1, 1, 9, 30);
        jdbcTemplate.update("UPDATE alert_rule SET updated_at = ? WHERE id = ?", future, id);
        AlertRuleEntity edited = management.update(42L, id, above(110));
        assertThat(edited.getUpdatedAt()).isAfter(future);

        assertThat(triggers.createTriggeredEvent(edited, BigDecimal.valueOf(111), "触发", "已到价", "MEDIUM"))
                .isPresent();
        AlertRuleEntity triggered = management.requireOwned(42L, id);
        assertThat(triggered.getUpdatedAt()).isAfter(edited.getUpdatedAt());
        AlertRuleEntity disabled = management.toggle(42L, id, false);
        assertThat(disabled.getUpdatedAt()).isAfter(triggered.getUpdatedAt());
        assertThat(disabled.getTriggeredValue()).isEqualByComparingTo("111");
        assertThat(disabled.getTriggered()).isTrue();

        management.reset(42L, id);
        AlertRuleEntity reset = management.requireOwned(42L, id);
        assertThat(reset.getUpdatedAt()).isAfter(disabled.getUpdatedAt());
        assertThat(reset.getTriggered()).isFalse();
        assertThat(reset.getTriggeredValue()).isNull();
        assertThat(reset.getTriggeredAt()).isNull();
        assertThat(reset.getEnabled()).isFalse();
    }

    @Test
    void otherUsersCannotChangeARuleOrInvalidateItsSnapshot() {
        Long id = management.create(42L, above(100)).getId();
        AlertRuleEntity snapshot = management.requireOwned(42L, id);
        assertThatThrownBy(() -> management.update(43L, id, above(110))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> management.toggle(43L, id, false)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> management.reset(43L, id)).isInstanceOf(BusinessException.class);
        assertThat(management.requireOwned(42L, id)).isEqualTo(snapshot);
    }

    private static AlertRuleCommand above(int price) {
        return new AlertRuleCommand("600519", "贵州茅台", "PRICE", "ABOVE", BigDecimal.valueOf(price),
                true, false, 30, null, null);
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
    @Import({AlertEventService.class, AlertRuleManagementService.class, AlertRuleService.class,
            AlertTriggerService.class, AlertDeliveryLogService.class, MyBatisMetaObjectHandler.class})
    static class TestApplication {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
