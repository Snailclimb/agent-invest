package com.agentinvest.analysis.verification;

import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureDiagnosticsVO;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.stock.crawler.model.KLineData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.Map;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AnalysisVerificationServiceTest {

    private AnalysisVerificationMapper verificationMapper;
    private AnalysisVerdictMapper verdictMapper;
    private MarketDataService marketDataService;
    private AnalysisVerificationService service;

    @BeforeEach
    void setUp() {
        verificationMapper = mock(AnalysisVerificationMapper.class);
        when(verificationMapper.updateResultIfCurrent(any(), any(), any())).thenReturn(1);
        verdictMapper = mock(AnalysisVerdictMapper.class);
        marketDataService = mock(MarketDataService.class);
        service = new AnalysisVerificationService(verificationMapper, verdictMapper, marketDataService);
        ReflectionTestUtils.setField(service, "neutralThresholdPct", 3);
        ReflectionTestUtils.setField(service, "defaultHorizonDays", 5);
        ReflectionTestUtils.setField(service, "klineToleranceDays", 3);
        ReflectionTestUtils.setField(service, "maxKlineLookbackDays", 365);
        ReflectionTestUtils.setField(service, "benchmarkStockCode", "sh000300");
    }

    @ParameterizedTest
    @CsvSource({"PARTIAL,NEUTRAL", "PARTIAL,BULLISH", "FAILED,BEARISH", "SUCCESS,UNKNOWN", "SUCCESS,NEUTRAL"})
    void onlyExplicitNeutralPredictionCanHitOnFlatPrices(String extractionStatus, String stance) {
        var date = LocalDate.of(2026, 1, 5);
        var task = AnalysisVerificationEntity.builder().id(1L).verdictId(10L).status("PENDING")
                .version(2L).verifyAt(date.plusDays(1).atStartOfDay()).entryPrice(BigDecimal.TEN).build();
        var verdict = AnalysisVerdictEntity.builder().id(10L).stockCode("sh600519").horizonDays(1)
                .createdAt(date.atStartOfDay()).extractionStatus(extractionStatus).stance(stance).build();
        when(verificationMapper.selectList(any())).thenReturn(List.of(task));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        when(marketDataService.getUnadjustedKLineDataResult(anyString(), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(List.of(kline(date.plusDays(1), "10", "10", "10")), "test"));

        assertEquals(1, service.verifyDueItems(1, new VerificationRunControl()).processed());

        verify(verificationMapper).updateResultIfCurrent(task, "PENDING", 2L);
        if ("SUCCESS".equals(extractionStatus) && "NEUTRAL".equals(stance)) {
            assertEquals("VERIFIED", task.getStatus());
            assertEquals(Boolean.TRUE, task.getDirectionHit());
            assertEquals(new BigDecimal("80.00"), task.getScore());
        } else {
            verifyNoInteractions(marketDataService);
            assertEquals("SKIPPED", task.getStatus());
            assertNotNull(task.getErrorMessage());
            assertNull(task.getDirectionHit());
            assertNull(task.getScore());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "QFQ"})
    void incompatibleStockBasisRemainsPendingWithoutPublishingReturn(String basis) {
        var date = LocalDate.now().minusDays(10);
        var pending = AnalysisVerificationEntity.builder().id(3L).verdictId(30L).sessionId("basis")
                .userId(7L).stockCode("sh600519").status("PENDING")
                .verifyAt(date.atStartOfDay()).entryPrice(BigDecimal.TEN).build();
        var verdict = AnalysisVerdictEntity.builder().id(30L).sessionId("basis").userId(7L)
                .stockCode("sh600519").extractionStatus("SUCCESS").stance("BULLISH").horizonDays(1).entryPrice(BigDecimal.TEN)
                .createdAt(date.atStartOfDay()).build();
        var row = kline(date.plusDays(1), "12", "12", "11");
        row.setAdjustment(com.stock.crawler.model.PriceAdjustment.valueOf(basis));
        when(verificationMapper.selectList(any())).thenReturn(List.of(pending));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        when(marketDataService.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(List.of(row), "test"));
        service.verifyDueItems(100, new VerificationRunControl());
        verify(verificationMapper).updateResultIfCurrent(eq(pending), any(), any());
        assertEquals("PENDING", pending.getStatus());
        assertEquals("kline query incompatible_basis", pending.getErrorMessage());
        assertNull(pending.getReturnPct());
        assertNull(pending.getExcessReturnPct());
    }

    @Test
    void verifyDueItems_keepsReferenceReturnButDoesNotPublishUnprovenExcess() {
        LocalDate analysisDate = LocalDate.of(2026, 1, 5);
        AnalysisVerificationEntity pending = AnalysisVerificationEntity.builder()
                .id(1L)
                .verdictId(10L)
                .sessionId("session-verification")
                .userId(7L)
                .stockCode("sh600519")
                .status("PENDING")
                .verifyAt(analysisDate.plusDays(2).atStartOfDay())
                .entryPrice(new BigDecimal("10.00"))
                .build();
        AnalysisVerdictEntity verdict = AnalysisVerdictEntity.builder()
                .id(10L)
                .sessionId("session-verification")
                .userId(7L)
                .stockCode("sh600519")
                .extractionStatus("SUCCESS").stance("BULLISH")
                .horizonDays(2)
                .entryPrice(new BigDecimal("10.00"))
                .createdAt(LocalDateTime.of(analysisDate, java.time.LocalTime.NOON))
                .build();

        when(verificationMapper.selectList(any())).thenReturn(List.of(pending));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        when(marketDataService.getUnadjustedKLineDataResult(anyString(), eq("day"), anyInt()))
                .thenAnswer(invocation -> {
                    String code = invocation.getArgument(0);
                    if ("sh000300".equals(code)) {
                        return KLineQueryResult.fresh(List.of(
                                kline(analysisDate, "100", "100", "100"),
                                kline(analysisDate.plusDays(1), "101", "101", "101"),
                                kline(analysisDate.plusDays(2), "102", "102", "102")), "test");
                    }
                    return KLineQueryResult.fresh(List.of(
                            kline(analysisDate.plusDays(1), "11", "11", "10.5"),
                            kline(analysisDate.plusDays(2), "12", "12", "11")), "test");
                });

        int processed = service.verifyDueItems(100, new VerificationRunControl()).processed();

        assertEquals(1, processed);
        ArgumentCaptor<AnalysisVerificationEntity> captor =
                ArgumentCaptor.forClass(AnalysisVerificationEntity.class);
        verify(verificationMapper).updateResultIfCurrent(captor.capture(), any(), any());
        AnalysisVerificationEntity updated = captor.getValue();
        assertEquals("VERIFIED", updated.getStatus());
        assertEquals(new BigDecimal("20.0000"), updated.getReturnPct());
        assertEquals(new BigDecimal("2.0000"), updated.getBenchmarkReturnPct());
        assertNull(updated.getExcessReturnPct());
        assertEquals("NOT_COMPARABLE", updated.getDetail().get("comparisonStatus"));
        assertEquals("ALIGNED_UNADJUSTED_WINDOW_V3", updated.getDetail().get("calculationVersion"));
        assertNull(updated.getErrorMessage());
    }

    @Test
    void verifyDueItems_keepsPendingWhenTradingDayWindowIsStillInsufficient() {
        LocalDate analysisDate = LocalDate.now().minusDays(30);
        AnalysisVerificationEntity pending = AnalysisVerificationEntity.builder()
                .id(2L).verdictId(20L).sessionId("long-horizon").userId(7L)
                .stockCode("sh600519").status("PENDING")
                .verifyAt(LocalDateTime.now().minusDays(10))
                .entryPrice(new BigDecimal("10.00")).build();
        AnalysisVerdictEntity verdict = AnalysisVerdictEntity.builder()
                .id(20L).sessionId("long-horizon").userId(7L).stockCode("sh600519")
                .extractionStatus("SUCCESS").stance("BULLISH").horizonDays(20).entryPrice(new BigDecimal("10.00"))
                .createdAt(analysisDate.atStartOfDay()).build();
        when(verificationMapper.selectList(any())).thenReturn(List.of(pending));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        when(marketDataService.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(
                        List.of(kline(analysisDate.plusDays(1), "11", "11", "10")), "test"));

        service.verifyDueItems(100, new VerificationRunControl()).processed();

        ArgumentCaptor<AnalysisVerificationEntity> captor =
                ArgumentCaptor.forClass(AnalysisVerificationEntity.class);
        verify(verificationMapper).updateResultIfCurrent(captor.capture(), any(), any());
        assertEquals("PENDING", captor.getValue().getStatus());
        assertEquals("insufficient kline data", captor.getValue().getErrorMessage());
        assertNotNull(captor.getValue().getDetail().get("klineInsufficientSince"));
    }

    @Test
    void verifyDueItems_keepsPendingWhenKlineProviderIsRateLimited() {
        LocalDate analysisDate = LocalDate.now().minusDays(10);
        AnalysisVerificationEntity pending = AnalysisVerificationEntity.builder()
                .id(3L).verdictId(30L).sessionId("rate-limited").userId(7L)
                .stockCode("sz002034").status("PENDING")
                .verifyAt(LocalDateTime.now().minusDays(1))
                .entryPrice(new BigDecimal("10.00")).build();
        AnalysisVerdictEntity verdict = AnalysisVerdictEntity.builder()
                .id(30L).sessionId("rate-limited").userId(7L).stockCode("sz002034")
                .extractionStatus("SUCCESS").stance("NEUTRAL").horizonDays(5).entryPrice(new BigDecimal("10.00"))
                .createdAt(analysisDate.atStartOfDay()).build();
        when(verificationMapper.selectList(any())).thenReturn(List.of(pending));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        Instant retryAt = Instant.now().plusSeconds(60);
        when(marketDataService.getUnadjustedKLineDataResult(eq("sz002034"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.empty("rate_limited")
                        .withFailureDetails("EastMoney", "local_rate_limit", retryAt));

        service.verifyDueItems(100, new VerificationRunControl()).processed();

        ArgumentCaptor<AnalysisVerificationEntity> captor =
                ArgumentCaptor.forClass(AnalysisVerificationEntity.class);
        verify(verificationMapper).updateResultIfCurrent(captor.capture(), any(), any());
        assertEquals("PENDING", captor.getValue().getStatus());
        assertEquals("kline query rate_limited", captor.getValue().getErrorMessage());
        var stored = captor.getValue();
        LocalDateTime failedAt = stored.getUpdatedAt();
        Instant observedAt = Instant.parse((String) stored.getDetail().get("klineQueryFirstFailureAt"));
        var latest = (Map<?, ?>) stored.getDetail().get("klineQueryFailure");
        assertEquals(failedAt.toString(), stored.getDetail().get("klineQueryFailureSince"));
        assertEquals(failedAt.plusDays(1), stored.getVerifyAt());
        assertEquals(failedAt, LocalDateTime.ofInstant(observedAt, ZoneId.systemDefault()));
        assertEquals(observedAt.toString(), latest.get("latestFailureAt"));
        var diagnostics = AnalysisVerificationFailureDiagnosticsVO.fromDetail(stored.getErrorMessage(), stored.getDetail());
        assertNotNull(diagnostics);
        assertEquals("rate_limited", diagnostics.outcome());
        assertEquals("EastMoney", diagnostics.source());
        assertEquals("local_rate_limit", diagnostics.reason());
        assertEquals(observedAt, diagnostics.firstFailureAt());
        assertEquals(observedAt, diagnostics.latestFailureAt());
        assertEquals(retryAt, diagnostics.suggestedRetryAt());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void verifyDueItems_stopsRetryingAfterKlineQueryFailureWindow(boolean legacy) {
        LocalDate analysisDate = LocalDate.now().minusDays(10);
        LocalDateTime firstFailure = LocalDateTime.now().minusDays(3).minusHours(1);
        // 模拟 JVM 更换时区后两种时间落在重试窗口的两侧。
        Instant firstFailureAt = firstFailure.atZone(ZoneId.systemDefault()).toInstant()
                .plus(legacy ? 0 : 4, ChronoUnit.HOURS);
        LocalDateTime verifyAt = LocalDateTime.now().minusDays(1);
        LinkedHashMap<String, Object> detail = new LinkedHashMap<>();
        detail.put("klineQueryFailureSince", firstFailure.toString());
        if (!legacy) detail.put("klineQueryFirstFailureAt", firstFailureAt.toString());
        detail.put("klineQueryFailure", Map.of(
                "outcome", "rate_limited", "source", "BaiduKLine", "reason", "upstream_cooldown",
                "suggestedRetryAt", Instant.now().toString()));
        AnalysisVerificationEntity pending = AnalysisVerificationEntity.builder()
                .id(5L).verdictId(50L).sessionId("provider-failure-expired").userId(7L)
                .stockCode("sz002034").status("PENDING")
                .verifyAt(verifyAt)
                .entryPrice(new BigDecimal("10.00"))
                .detail(detail)
                .build();
        AnalysisVerdictEntity verdict = AnalysisVerdictEntity.builder()
                .id(50L).sessionId("provider-failure-expired").userId(7L).stockCode("sz002034")
                .extractionStatus("SUCCESS").stance("NEUTRAL").horizonDays(5).entryPrice(new BigDecimal("10.00"))
                .createdAt(analysisDate.atStartOfDay()).build();
        when(verificationMapper.selectList(any())).thenReturn(List.of(pending));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        when(marketDataService.getUnadjustedKLineDataResult(eq("sz002034"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.empty("timeout"));

        service.verifyDueItems(100, new VerificationRunControl()).processed();

        ArgumentCaptor<AnalysisVerificationEntity> captor =
                ArgumentCaptor.forClass(AnalysisVerificationEntity.class);
        verify(verificationMapper).updateResultIfCurrent(captor.capture(), any(), any());
        assertEquals("FAILED", captor.getValue().getStatus());
        assertEquals("kline query timeout after retry window", captor.getValue().getErrorMessage());
        var stored = captor.getValue();
        var diagnostics = AnalysisVerificationFailureDiagnosticsVO.fromDetail(stored.getErrorMessage(), stored.getDetail());
        assertNotNull(diagnostics);
        assertEquals("timeout", diagnostics.outcome());
        assertEquals(firstFailure.toString(), stored.getDetail().get("klineQueryFailureSince"));
        assertEquals(legacy ? null : firstFailureAt.toString(), stored.getDetail().get("klineQueryFirstFailureAt"));
        assertEquals(verifyAt, stored.getVerifyAt());
        assertEquals(firstFailureAt, diagnostics.firstFailureAt());
        assertEquals(stored.getUpdatedAt(), LocalDateTime.ofInstant(diagnostics.latestFailureAt(), ZoneId.systemDefault()));
        assertNull(diagnostics.source());
        assertNull(diagnostics.reason());
        assertNull(diagnostics.suggestedRetryAt());
    }

    @Test
    void verifyDueItems_keepsPendingAfterLongInsufficientKlineWait() {
        LocalDate analysisDate = LocalDate.now().minusDays(30);
        LinkedHashMap<String, Object> detail = new LinkedHashMap<>();
        String insufficientSince = LocalDateTime.now().minusDays(90).toString();
        detail.put("klineInsufficientSince", insufficientSince);
        AnalysisVerificationEntity pending = AnalysisVerificationEntity.builder()
                .id(4L).verdictId(40L).sessionId("insufficient-expired").userId(7L)
                .stockCode("sh600519").status("PENDING")
                .verifyAt(LocalDateTime.now().minusDays(1))
                .entryPrice(new BigDecimal("10.00"))
                .detail(detail)
                .build();
        AnalysisVerdictEntity verdict = AnalysisVerdictEntity.builder()
                .id(40L).sessionId("insufficient-expired").userId(7L).stockCode("sh600519")
                .extractionStatus("SUCCESS").stance("BULLISH").horizonDays(20).entryPrice(new BigDecimal("10.00"))
                .createdAt(analysisDate.atStartOfDay()).build();
        when(verificationMapper.selectList(any())).thenReturn(List.of(pending));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        when(marketDataService.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(
                        List.of(kline(analysisDate.plusDays(1), "11", "11", "10")), "test"));

        service.verifyDueItems(100, new VerificationRunControl()).processed();

        ArgumentCaptor<AnalysisVerificationEntity> captor =
                ArgumentCaptor.forClass(AnalysisVerificationEntity.class);
        verify(verificationMapper).updateResultIfCurrent(captor.capture(), any(), any());
        assertEquals("PENDING", captor.getValue().getStatus());
        assertEquals("insufficient kline data", captor.getValue().getErrorMessage());
        assertEquals(insufficientSince, captor.getValue().getDetail().get("klineInsufficientSince"));
        assertTrue(captor.getValue().getVerifyAt().isAfter(LocalDateTime.now()));
    }

    @Test
    void suspendedStockUsesItsActualNthBarDateForBenchmark() {
        var date = LocalDate.of(2026, 1, 5);
        var updated = verifyWindow(Map.of(), KLineQueryResult.fresh(List.of(
                kline(date, "100", "100", "100"),
                kline(date.plusDays(1), "101", "101", "101"),
                kline(date.plusDays(2), "102", "102", "102"),
                kline(date.plusDays(4), "110", "110", "110")), "test"));
        assertEquals(new BigDecimal("20.0000"), updated.getReturnPct());
        assertEquals(new BigDecimal("10.0000"), updated.getBenchmarkReturnPct());
        assertEquals("2026-01-06", updated.getDetail().get("stockWindowStartDate"));
        assertEquals("2026-01-09", updated.getDetail().get("stockWindowEndDate"));
        assertEquals("2026-01-09", updated.getDetail().get("benchmarkEndDate"));
        assertNull(updated.getExcessReturnPct());
    }

    @ParameterizedTest
    @ValueSource(strings = {"MISSING_START_CLOSE", "MISSING_END_CLOSE", "EMPTY_DATA", "QUERY_TIMEOUT", "QUERY_ERROR", "INVALID_PRICE", "INCOMPATIBLE_PRICE_BASIS"})
    void unavailableBenchmarkNeverInventsStartEndOrZeroReturn(String reason) {
        var date = LocalDate.of(2026, 1, 5);
        KLineQueryResult result = switch (reason) {
            case "MISSING_START_CLOSE" -> KLineQueryResult.fresh(List.of(
                    kline(date.plusDays(1), "101", "101", "101"),
                    kline(date.plusDays(4), "110", "110", "110")), "test");
            case "MISSING_END_CLOSE" -> KLineQueryResult.fresh(List.of(
                    kline(date, "100", "100", "100"),
                    kline(date.plusDays(3), "109", "109", "109")), "test");
            case "INVALID_PRICE" -> KLineQueryResult.fresh(List.of(
                    kline(date, "0", "0", "0"),
                    kline(date.plusDays(4), "110", "110", "110")), "test");
            case "INCOMPATIBLE_PRICE_BASIS" -> {
                var row = kline(date, "100", "100", "100");
                row.setAdjustment(com.stock.crawler.model.PriceAdjustment.UNKNOWN);
                yield KLineQueryResult.fresh(List.of(row), "test");
            }
            case "QUERY_TIMEOUT" -> KLineQueryResult.empty("timeout");
            case "QUERY_ERROR" -> null; // helper 模拟 Provider 抛异常
            default -> KLineQueryResult.fresh(List.of(), "test");
        };
        var updated = verifyWindow(Map.of(), result);
        assertEquals("VERIFIED", updated.getStatus());
        assertEquals(new BigDecimal("20.0000"), updated.getReturnPct());
        assertNull(updated.getBenchmarkReturnPct());
        assertNull(updated.getExcessReturnPct());
        assertEquals(reason, updated.getDetail().get("benchmarkUnavailableReason"));
        assertEquals("BENCHMARK_UNAVAILABLE", updated.getDetail().get("comparisonReasonCode"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2026-01-05T10:30:00", "2026-01-05T16:00:00"})
    void unknownIntradayAndAfterCloseQuoteTimesCannotProvePriceBasis(String quoteTime) {
        var date = LocalDate.of(2026, 1, 5);
        var snapshot = new LinkedHashMap<String, Object>();
        if (!quoteTime.isEmpty()) snapshot.put("quoteTime", quoteTime);
        snapshot.put("quoteSource", "test-provider");
        snapshot.put("referencePriceBasis", "LIVE_QUOTE");
        var updated = verifyWindow(snapshot, KLineQueryResult.fresh(List.of(
                kline(date.minusDays(3), "100", "100", "100"),
                kline(date.plusDays(4), "110", "110", "110")), "test"));
        assertEquals(quoteTime.isEmpty() ? null : quoteTime, updated.getDetail().get("referencePriceTime"));
        assertEquals("2026-01-02", updated.getDetail().get("benchmarkStartDate"));
        assertEquals("UNADJUSTED", updated.getDetail().get("stockPriceBasis"));
        assertEquals("REFERENCE_BASIS_UNCONFIRMED", updated.getDetail().get("comparisonReasonCode"));
        assertNull(updated.getExcessReturnPct());
    }

    private AnalysisVerificationEntity verifyWindow(Map<String, Object> snapshot, KLineQueryResult benchmark) {
        var date = LocalDate.of(2026, 1, 5);
        // 预置旧差值，确认新计算会清除它而非误留。
        var pending = AnalysisVerificationEntity.builder().id(9L).verdictId(90L).sessionId("alignment")
                .userId(7L).stockCode("sh600519").status("PENDING")
                .entryPrice(BigDecimal.TEN).benchmarkReturnPct(BigDecimal.ONE).excessReturnPct(BigDecimal.ONE)
                .verifyAt(date.plusDays(2).atStartOfDay()).build();
        var verdict = AnalysisVerdictEntity.builder().id(90L).sessionId("alignment").userId(7L)
                .stockCode("sh600519").extractionStatus("SUCCESS").stance("BULLISH").horizonDays(2).entryPrice(BigDecimal.TEN)
                .dataSnapshot(snapshot).createdAt(date.atTime(12, 0)).build();
        when(verificationMapper.selectList(any())).thenReturn(List.of(pending));
        when(verdictMapper.selectByIds(any())).thenReturn(List.of(verdict));
        when(marketDataService.getUnadjustedKLineDataResult(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(KLineQueryResult.fresh(List.of(
                        kline(date.plusDays(1), "11", "11", "10.5"),
                        kline(date.plusDays(4), "12", "12", "11")), "test"));
        if (benchmark == null) {
            when(marketDataService.getUnadjustedKLineDataResult(eq("sh000300"), eq("day"), anyInt()))
                    .thenThrow(new IllegalStateException("provider unavailable"));
        } else {
            when(marketDataService.getUnadjustedKLineDataResult(eq("sh000300"), eq("day"), anyInt())).thenReturn(benchmark);
        }
        assertEquals(1, service.verifyDueItems(100, new VerificationRunControl()).processed());
        verify(verificationMapper).updateResultIfCurrent(eq(pending), any(), any());
        return pending;
    }

    private KLineData kline(LocalDate date, String close, String high, String low) {
        KLineData data = new KLineData();
        data.setAdjustment(com.stock.crawler.model.PriceAdjustment.UNADJUSTED);
        data.setDate(date);
        data.setClose(new BigDecimal(close));
        data.setHigh(new BigDecimal(high));
        data.setLow(new BigDecimal(low));
        return data;
    }
}
