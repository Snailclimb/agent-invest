package com.agentinvest.monitor;

import com.agentinvest.monitor.mapper.WatchlistDailyReportMapper;
import com.agentinvest.monitor.mapper.WatchlistDailyReportMapper.LatestView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(classes = WatchlistDailyReportMapperPostgresIntegrationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "mybatis-plus.mapper-locations=classpath:/mapper/WatchlistDailyReportMapper.xml")
class WatchlistDailyReportMapperPostgresIntegrationTest {

    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withEnv("POSTGRES_USER", "agentinvest").withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "daily_report_test").withExposedPorts(5432);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost()
                + ":" + POSTGRES.getMappedPort(5432) + "/daily_report_test");
        registry.add("spring.datasource.username", () -> "agentinvest");
        registry.add("spring.datasource.password", () -> "test-only");
    }

    @Autowired private WatchlistDailyReportMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void schema() {
        jdbc.execute("DROP TABLE IF EXISTS analysis_verification, analysis_verdict");
        jdbc.execute("""
                CREATE TABLE analysis_verdict (
                    id BIGSERIAL PRIMARY KEY,
                    session_id VARCHAR(50) NOT NULL UNIQUE,
                    user_id BIGINT NOT NULL,
                    stock_code VARCHAR(10) NOT NULL,
                    stance VARCHAR(20) NOT NULL,
                    action VARCHAR(20),
                    extraction_status VARCHAR(20) NOT NULL DEFAULT 'SUCCESS',
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
        // 与 V13 一致：(user_id, stock_code, created_at DESC) 支撑按用户和股票取最近观点。
        jdbc.execute("""
                CREATE INDEX idx_analysis_verdict_user_stock_created
                    ON analysis_verdict(user_id, stock_code, created_at DESC)
                """);
        jdbc.execute("""
                CREATE TABLE analysis_verification (
                    id BIGSERIAL PRIMARY KEY,
                    verdict_id BIGINT NOT NULL UNIQUE REFERENCES analysis_verdict(id) ON DELETE CASCADE,
                    session_id VARCHAR(50) NOT NULL,
                    user_id BIGINT NOT NULL,
                    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
                    verify_at TIMESTAMP NOT NULL,
                    return_pct NUMERIC(8, 4)
                )
                """);
    }

    @Test
    @DisplayName("latest verdict per requested code breaks same-time ties by id and never crosses users")
    void selectLatestViews_picksNewestVerdictAndStaysWithinUser() {
        seed();

        Map<String, LatestView> views = views(7L, "sh600519", "sh600036", "sh601318", "sh600000", "sz002594");

        // 请求 5 个代码：没有观点的 sz002594 不返回行，其余 4 个代码各返回一行。
        assertThat(views).containsOnlyKeys("sh600519", "sh600036", "sh601318", "sh600000");
        // 同股多条：创建时间相同时取 id 更大的 3；更早创建但 id 更大的 4 不能胜出。
        assertThat(views.get("sh600519").stance()).isEqualTo("NEUTRAL");
        assertThat(views.get("sh600519").action()).isEqualTo("WATCH");
        // 同一股票上另一用户有更新的观点，互不可见。
        LatestView otherUserView = views(8L, "sh600519").get("sh600519");
        assertThat(otherUserView.stance()).isEqualTo("BULLISH");
        assertThat(otherUserView.verificationStatus()).isEqualTo("VERIFIED");
        assertThat(otherUserView.returnPct()).isEqualByComparingTo("-8.1250");
        assertThat(views(9L, "sh600519")).isEmpty();
    }

    @Test
    @DisplayName("verification attaches only when verdict, user and session all match; failed verdicts stay")
    void selectLatestViews_attachesOnlyOwnedVerificationAndKeepsFailedVerdicts() {
        seed();

        Map<String, LatestView> views = views(7L, "sh600519", "sz000001", "sh600036", "sz300750", "sh601318");

        assertThat(views).containsOnlyKeys("sh600519", "sz000001", "sh600036", "sz300750", "sh601318");
        // 最新观点没有验证记录：观点保留，验证字段为 null。
        assertThat(views.get("sh600519").verificationStatus()).isNull();
        assertThat(views.get("sh600519").returnPct()).isNull();
        // verdict_id 匹配但 user_id 不是当前用户：不附带。
        assertThat(views.get("sz000001").action()).isEqualTo("HOLD");
        assertThat(views.get("sz000001").verificationStatus()).isNull();
        // verdict_id、user_id 匹配但 session_id 不一致：不附带。
        assertThat(views.get("sh600036").action()).isEqualTo("REDUCE");
        assertThat(views.get("sh600036").verificationStatus()).isNull();
        // 最新观点抽取失败且验证异常：不跳过，也不回退到更早已验证的观点。
        assertThat(views.get("sz300750").stance()).isEqualTo("BULLISH");
        assertThat(views.get("sz300750").action()).isNull();
        assertThat(views.get("sz300750").verificationStatus()).isEqualTo("FAILED");
        assertThat(views.get("sz300750").returnPct()).isNull();
        // 数值按 NUMERIC(8, 4) 精度原样映射。
        assertThat(views.get("sh601318").verificationStatus()).isEqualTo("VERIFIED");
        assertThat(views.get("sh601318").returnPct()).isEqualByComparingTo("12.3456");
    }

    /**
     * 用户 7 与用户 8 在同一股票上各有观点；验证归属分别构造出匹配、user_id 不匹配、session_id 不匹配三种情况。
     */
    private void seed() {
        verdict(1, 7, "sh600519", "s1", "BEARISH", "AVOID", "SUCCESS", "2026-01-05T10:00:00");
        verification(1, 7, "s1", "VERIFIED", "-2.5");
        verdict(2, 7, "sh600519", "s2", "BULLISH", "BUY", "SUCCESS", "2026-01-06T10:00:00");
        verdict(3, 7, "sh600519", "s3", "NEUTRAL", "WATCH", "SUCCESS", "2026-01-06T10:00:00");
        verdict(4, 7, "sh600519", "s4", "BULLISH", "HOLD", "SUCCESS", "2026-01-04T10:00:00");
        verdict(5, 8, "sh600519", "s5", "BULLISH", "BUY", "SUCCESS", "2026-01-08T10:00:00");
        verification(5, 8, "s5", "VERIFIED", "-8.1250");
        verdict(6, 7, "sz000001", "s6", "BULLISH", "HOLD", "SUCCESS", "2026-01-07T10:00:00");
        verification(6, 8, "s6", "VERIFIED", "99");
        verdict(7, 7, "sh600036", "s7", "BEARISH", "REDUCE", "SUCCESS", "2026-01-07T10:00:00");
        verification(7, 7, "s7-other", "VERIFIED", "99");
        verdict(8, 7, "sz300750", "s8", "BULLISH", null, "FAILED", "2026-01-07T10:00:00");
        verification(8, 7, "s8", "FAILED", null);
        verdict(9, 7, "sz300750", "s9", "BEARISH", "AVOID", "SUCCESS", "2026-01-06T10:00:00");
        verification(9, 7, "s9", "VERIFIED", "5.5");
        verdict(10, 7, "sh601318", "s10", "BEARISH", "AVOID", "SUCCESS", "2026-01-07T10:00:00");
        verification(10, 7, "s10", "VERIFIED", "12.3456");
        verdict(11, 7, "sh600000", "s11", "BULLISH", "BUY", "SUCCESS", "2026-01-09T10:00:00");
    }

    private void verdict(long id, long userId, String stockCode, String sessionId, String stance, String action,
            String extractionStatus, String createdAt) {
        jdbc.update("""
                INSERT INTO analysis_verdict
                    (id, session_id, user_id, stock_code, stance, action, extraction_status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, sessionId, userId, stockCode, stance, action, extractionStatus,
                LocalDateTime.parse(createdAt));
    }

    private void verification(long verdictId, long userId, String sessionId, String status, String returnPct) {
        jdbc.update("""
                INSERT INTO analysis_verification (verdict_id, user_id, session_id, status, verify_at, return_pct)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, ?)
                """, verdictId, userId, sessionId, status,
                returnPct == null ? null : new BigDecimal(returnPct));
    }

    private Map<String, LatestView> views(long userId, String... codes) {
        return mapper.selectLatestViews(userId, List.of(codes)).stream()
                .collect(Collectors.toMap(LatestView::stockCode, Function.identity()));
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @MapperScan("com.agentinvest.monitor.mapper")
    static class TestApplication { }
}
