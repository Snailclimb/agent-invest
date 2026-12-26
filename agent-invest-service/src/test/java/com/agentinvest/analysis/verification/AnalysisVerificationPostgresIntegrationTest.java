package com.agentinvest.analysis.verification;

import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.strategy.StrategyService;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.PriceAdjustment;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

@Testcontainers
@SpringBootTest(classes = AnalysisVerificationPostgresIntegrationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AnalysisVerificationPostgresIntegrationTest {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withEnv("POSTGRES_USER", "agentinvest").withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "verification_test").withExposedPorts(5432);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost()
                + ":" + POSTGRES.getMappedPort(5432) + "/verification_test");
        registry.add("spring.datasource.username", () -> "agentinvest");
        registry.add("spring.datasource.password", () -> "test-only");
    }

    @Autowired private AnalysisVerificationService service;
    @Autowired private AnalysisVerificationMapper mapper;
    @Autowired private AnalysisVerdictMapper verdictMapper;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private MarketDataService market;

    @BeforeEach
    void schema() {
        jdbc.execute("DROP TABLE IF EXISTS analysis_verification, analysis_verdict");
        jdbc.execute("""
                CREATE TABLE analysis_verdict (
                    id BIGSERIAL PRIMARY KEY, session_id VARCHAR(50), user_id BIGINT, stock_code VARCHAR(10),
                    stock_name VARCHAR(50), strategy_id BIGINT, analysis_mode VARCHAR(20), stance VARCHAR(20),
                    action VARCHAR(20), confidence NUMERIC, horizon_days INT, entry_price NUMERIC,
                    target_price NUMERIC, stop_loss_price NUMERIC, core_thesis TEXT, risk_points JSONB,
                    watch_points JSONB, data_snapshot JSONB, extraction_status VARCHAR(20) NOT NULL DEFAULT 'SUCCESS', extraction_error TEXT,
                    created_at TIMESTAMP
                )
                """);
        jdbc.execute("""
                CREATE TABLE analysis_verification (
                    id BIGSERIAL PRIMARY KEY, verdict_id BIGINT, session_id VARCHAR(50), user_id BIGINT,
                    stock_code VARCHAR(10), status VARCHAR(20), verify_at TIMESTAMP, verified_at TIMESTAMP,
                    entry_price NUMERIC, close_price NUMERIC, max_price NUMERIC, min_price NUMERIC,
                    return_pct NUMERIC, benchmark_return_pct NUMERIC, excess_return_pct NUMERIC,
                    direction_hit BOOLEAN, target_hit BOOLEAN, stop_loss_hit BOOLEAN, score NUMERIC,
                    detail JSONB, error_message TEXT, created_at TIMESTAMP, updated_at TIMESTAMP, version BIGINT NOT NULL DEFAULT 0
                )
                """);
    }

    @Test
    void pendingReviewFiltersInvalidVerdictsBeforeLimitingHistory() {
        jdbc.update("""
                INSERT INTO analysis_verdict (id, session_id, user_id, stock_code, stance, extraction_status, created_at)
                VALUES (1, 'queued', 7, 'sh600519', 'BULLISH', 'SUCCESS', '2026-01-01'),
                       (2, 'legacy', 7, 'sh600519', 'neutral', 'SUCCESS', '2026-01-02'),
                       (3, 'done', 7, 'sh600519', 'BEARISH', 'SUCCESS', '2026-01-03'),
                       (4, 'failed', 7, 'sh600519', 'UNKNOWN', 'FAILED', '2026-01-04'),
                       (5, 'inferred', 7, 'sh600519', 'NEUTRAL', 'PARTIAL', '2026-01-05'),
                       (6, 'invalid', 7, 'sh600519', 'UNKNOWN', 'SUCCESS', '2026-01-06')
                """);
        jdbc.update("""
                INSERT INTO analysis_verification (verdict_id, session_id, user_id, stock_code, status)
                VALUES (1, 'queued', 7, 'sh600519', 'PENDING'),
                       (3, 'done', 7, 'sh600519', 'VERIFIED'),
                       (5, 'inferred', 7, 'sh600519', 'PENDING')
                """);
        var review = new AnalysisReviewService(verdictMapper, mapper, market,
                mock(StrategyService.class), mock(AnalysisSessionMapper.class));
        ReflectionTestUtils.setField(review, "maxRecords", 2);

        var result = review.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                7L, "sh600519", null, null, null, null, "pending", 60));

        assertThat(result.getEvents()).extracting(event -> event.getSessionId()).containsExactly("queued", "legacy");
        assertThat(result.getSummary().getPendingCount()).isEqualTo(2);
        assertThat(result.getDistributions().getStatus()).containsEntry("PENDING", 2);
    }

    @Test
    void inferredPredictionsAreHiddenFromHistoryRetryAndHitRate() {
        jdbc.update("""
                INSERT INTO analysis_verdict (id, session_id, user_id, stock_code, stance, extraction_status)
                VALUES (1, 'explicit', 7, 'sh600519', 'NEUTRAL', 'SUCCESS'),
                       (2, 'inferred', 7, 'sh600519', 'NEUTRAL', 'PARTIAL'),
                       (3, 'missing', 7, 'sh600519', 'UNKNOWN', 'FAILED')
                """);
        jdbc.update("""
                INSERT INTO analysis_verification (verdict_id, session_id, user_id, stock_code, status, direction_hit, score)
                VALUES (1, 'explicit', 7, 'sh600519', 'VERIFIED', false, 30),
                       (2, 'inferred', 7, 'sh600519', 'VERIFIED', true, 80),
                       (3, 'missing', 7, 'sh600519', 'SKIPPED', NULL, NULL)
                """);

        var summary = service.getSummary(7L, "sh600519", null);
        assertThat(summary.getTotal()).isOne();
        assertThat(summary.getVerified()).isOne();
        assertThat(summary.getDirectionHitRate()).isZero();
        assertThat(summary.getAvgScore()).isEqualByComparingTo("30");
        assertThat(service.getBySessionId(7L, "explicit").getDirectionHit()).isFalse();
        assertThat(service.getSessionResult(7L, "inferred").get("verification")).isNull();
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                service.retrySession(7L, "missing", new VerificationRunControl()))
                .isInstanceOf(com.agentinvest.common.exception.BusinessException.class);
        verifyNoInteractions(market);
    }

    @Test
    void calculationClearsOldNumbersPersistsMetadataAndNeverRewritesVerifiedHistory() {
        jdbc.update("""
                INSERT INTO analysis_verdict (id, session_id, user_id, stock_code, stance, horizon_days, entry_price, created_at)
                VALUES (1, 'pending', 7, 'sh600519', 'BULLISH', 2, 10, '2026-01-05 12:00:00'),
                       (2, 'legacy', 7, 'sh600519', 'BULLISH', 2, 10, '2026-01-05 12:00:00')
                """);
        jdbc.update("""
                INSERT INTO analysis_verification (id, verdict_id, session_id, user_id, stock_code, status,
                    verify_at, entry_price, return_pct, benchmark_return_pct, excess_return_pct, score, detail)
                VALUES (1, 1, 'pending', 7, 'sh600519', 'PENDING', '2026-01-07', 10, NULL, 2, 18, NULL, NULL),
                       (2, 2, 'legacy', 7, 'sh600519', 'VERIFIED', '2026-01-07', 10, 20, 2, 18, 80, '{"old":true}')
                """);
        when(market.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(List.of(bar("2026-01-06", "11"), bar("2026-01-09", "12")), "test"));
        when(market.getUnadjustedKLineDataResult(eq("sh000300"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.empty("timeout"));

        assertThat(service.verifyDueItems(100, new VerificationRunControl()).processed()).isEqualTo(1);
        AnalysisVerificationEntity updated = mapper.selectById(1L);
        assertThat(updated.getStatus()).isEqualTo("VERIFIED");
        assertThat(updated.getReturnPct()).isEqualByComparingTo("20");
        assertThat(updated.getBenchmarkReturnPct()).isNull();
        assertThat(updated.getExcessReturnPct()).isNull();
        assertThat(updated.getDetail()).containsEntry("calculationVersion", "ALIGNED_UNADJUSTED_WINDOW_V3")
                .containsEntry("stockPriceBasis", "UNADJUSTED")
                .containsEntry("returnBasis", "PRICE_CHANGE_ONLY_NO_CORPORATE_ACTIONS")
                .containsEntry("stockWindowEndDate", "2026-01-09")
                .containsEntry("benchmarkUnavailableReason", "QUERY_TIMEOUT");
        var legacy = service.getBySessionId(7L, "legacy");
        assertThat(legacy.getExcessReturnPct()).isEqualByComparingTo("18");
        assertThat(legacy.getScore()).isEqualByComparingTo("80");
        assertThat(legacy.getReturnComparison().getComparisonStatus()).isEqualTo("LEGACY_UNKNOWN");
        assertThat(mapper.selectById(2L).getDetail()).containsOnlyKeys("old");
        assertThat(service.verifyDueItems(100, new VerificationRunControl()).processed()).isZero();
        var summary = service.getSummary(7L, "sh600519", null).getExcessReturnSummary();
        assertThat(summary.comparableCount()).isZero();
        assertThat(summary.excludedCount()).isEqualTo(2);
        assertThat(summary.legacyCount()).isEqualTo(1);
        assertThat(summary.avgExcessReturnPct()).isNull();
        assertThat(service.getBySessionId(8L, "legacy")).isNull();
    }

    @Test
    void lostOwnerCannotOverwriteReplacementAfterMarketCallResumes() throws Exception {
        seedPending();
        CountDownLatch inMarket = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        when(market.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt())).thenAnswer(inv -> {
            if (first.compareAndSet(true, false)) {
                inMarket.countDown();
                assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
                return KLineQueryResult.fresh(List.of(bar("2026-01-06", "11")), "old-owner");
            }
            return KLineQueryResult.fresh(List.of(bar("2026-01-06", "12")), "new-owner");
        });
        when(market.getUnadjustedKLineDataResult(eq("sh000300"), eq("day"), anyInt())).thenReturn(KLineQueryResult.empty("timeout"));
        var leases = mock(RedisLeaseService.class);
        var oldLease = mock(RedisLeaseService.Lease.class);
        var newLease = mock(RedisLeaseService.Lease.class);
        var ttl = Duration.ofMinutes(30);
        when(leases.tryAcquire(AnalysisVerificationRunCoordinator.LEASE_KEY, ttl))
                .thenReturn(Optional.of(oldLease), Optional.of(newLease));
        when(oldLease.renew(ttl)).thenReturn(false);
        var scheduler = mock(ScheduledExecutorService.class);
        AtomicReference<Runnable> renewal = new AtomicReference<>();
        doAnswer(inv -> { renewal.set(inv.getArgument(0)); return mock(ScheduledFuture.class); })
                .when(scheduler).scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any());
        var coordinator = new AnalysisVerificationRunCoordinator(service, leases, ttl, scheduler, new SimpleMeterRegistry());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var oldRun = executor.submit(() -> coordinator.run(100));
            try {
                assertThat(inMarket.await(10, TimeUnit.SECONDS)).isTrue();
                renewal.get().run();
                assertThat(coordinator.run(100).outcome()).isEqualTo(AnalysisVerificationRunCoordinator.RunOutcome.COMPLETED);
                var replacement = mapper.selectById(1L);
                assertThat(replacement.getDetail()).containsEntry("stockKlineSource", "new-owner");
                resume.countDown();
                var oldResult = oldRun.get(10, TimeUnit.SECONDS);
                assertThat(oldResult.outcome()).isEqualTo(AnalysisVerificationRunCoordinator.RunOutcome.LEASE_LOST);
                assertThat(oldResult.processed()).isZero();
                assertThat(mapper.selectById(1L)).isEqualTo(replacement);
                verify(oldLease).close();
                verify(newLease).close();
            } finally {
                resume.countDown();
            }
        }
    }

    @Test
    void databaseRejectsOldSnapshotEvenAfterItPassedFinalLocalCheck() throws Exception {
        seedPending();
        when(market.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(List.of(bar("2026-01-06", "12")), "test"));
        when(market.getUnadjustedKLineDataResult(eq("sh000300"), eq("day"), anyInt())).thenReturn(KLineQueryResult.empty("timeout"));
        CountDownLatch beforeUpdate = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        var pausedMapper = mock(AnalysisVerificationMapper.class, org.mockito.AdditionalAnswers.delegatesTo(mapper));
        doAnswer(inv -> {
            beforeUpdate.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return mapper.updateResultIfCurrent(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
        }).when(pausedMapper).updateResultIfCurrent(any(), any(), any());
        var oldService = new AnalysisVerificationService(pausedMapper, verdictMapper, market);
        org.springframework.test.util.ReflectionTestUtils.setField(oldService, "benchmarkStockCode", "sh000300");
        org.springframework.test.util.ReflectionTestUtils.setField(oldService, "maxKlineLookbackDays", 365);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var oldRun = executor.submit(() -> oldService.verifyDueItems(100, new VerificationRunControl()));
            try {
                assertThat(beforeUpdate.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(service.verifyDueItems(100, new VerificationRunControl()).processed()).isEqualTo(1);
                var replacement = mapper.selectById(1L);
                resume.countDown();
                var oldResult = oldRun.get(10, TimeUnit.SECONDS);
                assertThat(oldResult.processed()).isZero();
                assertThat(oldResult.stale()).isEqualTo(1);
                assertThat(mapper.selectById(1L)).isEqualTo(replacement);
                verify(pausedMapper, never()).updateById(any(AnalysisVerificationEntity.class));
            } finally {
                resume.countDown();
            }
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"VERIFIED", "FAILED", "PENDING", "SKIPPED"})
    void versionRejectsEveryLateResultEvenWhenStatusDidNotChange(String lateStatus) {
        seedPending();
        var old = mapper.selectById(1L);
        var replacement = mapper.selectById(1L);
        replacement.setVerifyAt(LocalDateTime.now().plusDays(1));
        replacement.setDetail(Map.of("owner", "replacement"));
        replacement.setErrorMessage("waiting for trading bars");
        assertThat(mapper.updateResultIfCurrent(replacement, "PENDING", 0L)).isEqualTo(1);
        var persisted = mapper.selectById(1L);
        assertThat(persisted.getVersion()).isEqualTo(1L);
        assertThat(persisted.getStatus()).isEqualTo("PENDING");
        old.setStatus(lateStatus);
        old.setDetail(Map.of("owner", "expired"));
        old.setErrorMessage("stale error");
        assertThat(mapper.updateResultIfCurrent(old, "PENDING", 0L)).isZero();
        assertThat(mapper.selectById(1L)).isEqualTo(persisted);
    }

    @Test
    void expectedStatusAndVersionAreBothRequiredAndLegacyFailedRowsCanProgress() {
        seedPending();
        var row = mapper.selectById(1L);
        assertThat(mapper.updateResultIfCurrent(row, "FAILED", 0L)).isZero();
        jdbc.update("UPDATE analysis_verification SET status='FAILED', error_message='kline data is empty' WHERE id=1");
        when(market.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(List.of(bar("2026-01-06", "12")), "test"));
        when(market.getUnadjustedKLineDataResult(eq("sh000300"), eq("day"), anyInt())).thenReturn(KLineQueryResult.empty("timeout"));
        assertThat(service.verifyDueItems(100, new VerificationRunControl()).processed()).isEqualTo(1);
        assertThat(mapper.selectById(1L).getStatus()).isEqualTo("VERIFIED");
        assertThat(mapper.selectById(1L).getVersion()).isEqualTo(1L);
        assertThat(mapper.selectById(1L).getErrorMessage()).isNull();
    }

    @Test
    void migrationInitializesVersionWithoutChangingHistoricalResult() throws Exception {
        seedPending();
        jdbc.execute("ALTER TABLE analysis_verification DROP COLUMN version");
        jdbc.update("UPDATE analysis_verification SET status='VERIFIED', detail='{\"legacy\":true}', return_pct=25 WHERE id=1");
        var path = java.nio.file.Path.of("../agent-invest-web/src/main/resources/db/migration/V28__analysis_verification_result_version.sql");
        if (!java.nio.file.Files.exists(path)) {
            path = java.nio.file.Path.of("agent-invest-web/src/main/resources/db/migration/V28__analysis_verification_result_version.sql");
        }
        jdbc.execute(java.nio.file.Files.readString(path));
        var row = mapper.selectById(1L);
        assertThat(row.getVersion()).isZero();
        assertThat(row.getStatus()).isEqualTo("VERIFIED");
        assertThat(row.getReturnPct()).isEqualByComparingTo("25");
        assertThat(row.getDetail()).containsEntry("legacy", true);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void retriesOnlySelectedOwnedFailureWithOriginalInputsAndChecksBasis(boolean unadjusted) {
        seedPending();
        jdbc.update("""
                UPDATE analysis_verification SET status='FAILED', entry_price=8,
                    error_message='kline query rate_limited after retry window',
                    detail='{"klineQueryFailureSince":"2026-01-06T00:00:00"}', version=2
                WHERE id=1;
                INSERT INTO analysis_verification (id, verdict_id, session_id, user_id, status, verify_at)
                VALUES (2, 2, 'unrelated', 7, 'PENDING', '2026-01-06')
                """);
        var stockBar = bar("2026-01-06", "12");
        if (!unadjusted) stockBar.setAdjustment(PriceAdjustment.UNKNOWN);
        when(market.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(List.of(stockBar), "fixture"));
        when(market.getUnadjustedKLineDataResult(eq("sh000300"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.empty("timeout"));
        var leases = mock(RedisLeaseService.class);
        var lease = mock(RedisLeaseService.Lease.class);
        when(leases.tryAcquire(eq(AnalysisVerificationRunCoordinator.LEASE_KEY), any(Duration.class)))
                .thenReturn(Optional.of(lease));
        var coordinator = new AnalysisVerificationRunCoordinator(service, leases, 30, new SimpleMeterRegistry());
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> coordinator.retrySession(9L, "race"))
                    .isInstanceOfSatisfying(com.agentinvest.common.exception.BusinessException.class,
                            error -> assertThat(error.getCode()).isEqualTo(404));
            verifyNoInteractions(market);
            var legacy = service.getBySessionId(7L, "race");
            assertThat(legacy.getFailureReason()).isEqualTo(
                    com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureReason.RATE_LIMITED);
            assertThat(legacy.getFailureDiagnostics().firstFailureAt()).isEqualTo(
                    LocalDateTime.parse("2026-01-06T00:00:00").atZone(ZoneId.systemDefault()).toInstant());
            assertThat(legacy.getFailureDiagnostics().source()).isNull();
            assertThat(legacy.getFailureDiagnostics().reason()).isNull();
            assertThat(legacy.getFailureDiagnostics().latestFailureAt()).isNull();
            assertThat(legacy.getFailureDiagnostics().suggestedRetryAt()).isNull();
            var result = coordinator.retrySession(7L, "race");
            assertThat(result.processed()).isEqualTo(1);
            var retried = mapper.selectById(1L);
            assertThat(retried.getVersion()).isEqualTo(3L);
            assertThat(retried.getEntryPrice()).isEqualByComparingTo("8");
            assertThat(verdictMapper.selectById(1L).getEntryPrice()).isEqualByComparingTo("10");
            assertThat(verdictMapper.selectById(1L).getStance()).isEqualTo("BULLISH");
            assertThat(mapper.selectById(2L).getVersion()).isZero();
            var view = service.getBySessionId(7L, "race");
            if (unadjusted) {
                assertThat(view.getStatus()).isEqualTo("VERIFIED");
                assertThat(view.getReturnPct()).isEqualByComparingTo("50");
                assertThat(view.getFailureReason()).isNull();
                assertThat(view.getFailureDiagnostics()).isNull();
                assertThat(retried.getDetail()).doesNotContainKeys(
                        "klineQueryFailure", "klineQueryFailureSince", "klineQueryFirstFailureAt");
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> coordinator.retrySession(7L, "race"))
                        .isInstanceOfSatisfying(com.agentinvest.common.exception.BusinessException.class,
                                error -> assertThat(error.getCode()).isEqualTo(409));
            } else {
                assertThat(view.getStatus()).isEqualTo("FAILED");
                assertThat(view.getReturnPct()).isNull();
                assertThat(view.getFailureReason()).isEqualTo(
                        com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureReason.INCOMPATIBLE_BASIS);
                assertThat(retried.getDetail()).containsKey("klineQueryFailure");
                var diagnostics = view.getFailureDiagnostics();
                assertThat(diagnostics.outcome()).isEqualTo("incompatible_basis");
                assertThat(diagnostics.source()).isEqualTo("fixture");
                assertThat(diagnostics.firstFailureAt()).isEqualTo(legacy.getFailureDiagnostics().firstFailureAt());
                assertThat(diagnostics.latestFailureAt()).isAfter(diagnostics.firstFailureAt());
                assertThat(diagnostics.suggestedRetryAt()).isNull();
                verify(market, never()).getUnadjustedKLineDataResult(eq("sh000300"), any(), anyInt());
            }
        } finally {
            coordinator.shutdown();
        }
    }

    @Test
    void v27AuditDetectsForeignQuoteOverwriteAndSettledRowsRemainUntouched() throws Exception {
        seedPending();
        // Use one connection so the temporary evidence table is available to the migration and the audit.
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("CREATE TEMP TABLE IF NOT EXISTS analysis_session (id VARCHAR(50), tool_evidence JSONB)");
                try {
                    statement.execute("""
                            INSERT INTO analysis_session VALUES
                            ('race', jsonb_build_array(jsonb_build_object(
                                'toolName','get_stock_quote','status','SUCCESS',
                                'output','- **股票**: 对照（sz000001） - **最新价**: 100'))),
                            ('settled', jsonb_build_array(jsonb_build_object(
                                'toolName','get_stock_quote','status','SUCCESS',
                                'output','- **股票**: 对照（sz000001） - **最新价**: 100')))
                            """);
                    statement.execute("""
                            UPDATE analysis_verdict SET data_snapshot =
                                '{"quotePrice":10,"quoteSource":"fixture","referencePriceBasis":"LIVE_QUOTE"}'
                            WHERE id = 1;
                            INSERT INTO analysis_verdict (id, session_id, stock_code, entry_price)
                            VALUES (2, 'settled', 'sh600519', 10);
                            INSERT INTO analysis_verification (id, verdict_id, session_id, status, entry_price, return_pct)
                            VALUES (2, 2, 'settled', 'VERIFIED', 10, 25)
                            """);
                    statement.execute(repositoryFile("agent-invest-web/src/main/resources/db/migration/"
                            + "V27__repair_analysis_reference_price_from_evidence.sql"));
                    try (var report = statement.executeQuery(repositoryFile("scripts/audit-v27-reference-prices.sql"))) {
                        assertThat(report.next()).isTrue();
                        assertThat(report.getString("status")).isEqualTo("PENDING");
                        assertThat(report.getInt("wrong_stock_matches")).isEqualTo(1);
                        assertThat(report.getInt("conflicting_basis_matches")).isEqualTo(1);
                        assertThat(report.next()).isTrue();
                        assertThat(report.getString("status")).isEqualTo("VERIFIED");
                        assertThat(report.getInt("wrong_stock_matches")).isZero();
                    }
                } finally {
                    statement.execute("DROP TABLE analysis_session");
                }
            } catch (java.io.IOException exception) {
                throw new IllegalStateException(exception);
            }
            return null;
        });
        assertThat(mapper.selectById(2L).getEntryPrice()).isEqualByComparingTo("10");
        assertThat(mapper.selectById(2L).getReturnPct()).isEqualByComparingTo("25");
    }

    private String repositoryFile(String name) throws java.io.IOException {
        var path = java.nio.file.Path.of(name);
        if (!java.nio.file.Files.exists(path)) path = java.nio.file.Path.of("..", name);
        return java.nio.file.Files.readString(path);
    }

    private void seedPending() {
        jdbc.update("""
                INSERT INTO analysis_verdict (id, session_id, user_id, stock_code, stance, horizon_days, entry_price, created_at)
                VALUES (1, 'race', 7, 'sh600519', 'BULLISH', 1, 10, '2026-01-05 12:00:00')
                """);
        jdbc.update("""
                INSERT INTO analysis_verification (id, verdict_id, session_id, user_id, stock_code, status, verify_at, entry_price)
                VALUES (1, 1, 'race', 7, 'sh600519', 'PENDING', '2026-01-06', 10)
                """);
    }

    private KLineData bar(String date, String close) {
        var bar = new KLineData();
        bar.setAdjustment(PriceAdjustment.UNADJUSTED);
        bar.setDate(LocalDate.parse(date));
        bar.setClose(new BigDecimal(close));
        bar.setHigh(bar.getClose());
        bar.setLow(bar.getClose());
        return bar;
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @MapperScan("com.agentinvest.analysis.verification.mapper")
    @Import(AnalysisVerificationService.class)
    static class TestApplication { }
}
