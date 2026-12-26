package com.agentinvest.analysis.verification;

import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.vo.AnalysisExcessReturnSummaryVO;
import com.agentinvest.analysis.verification.vo.AnalysisReturnComparisonVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisReturnComparisonTest {
    @Test
    void unadjustedV3ExposesWindowAndSourceWithoutBecomingLegacyOrComparable() {
        var detail = Map.<String, Object>of(
                "calculationVersion", "ALIGNED_UNADJUSTED_WINDOW_V3",
                "comparisonStatus", "NOT_COMPARABLE",
                "comparisonReason", "Reference start and corporate actions are not aligned",
                "stockPriceBasis", "UNADJUSTED",
                "stockKlineSource", "Sina",
                "stockWindowStartDate", "2026-01-06",
                "stockWindowEndDate", "2026-01-09");
        var view = AnalysisReturnComparisonVO.fromDetail(detail, "VERIFIED");
        assertThat(view.getCalculationVersion()).isEqualTo("ALIGNED_UNADJUSTED_WINDOW_V3");
        assertThat(view.getComparisonStatus()).isEqualTo("NOT_COMPARABLE");
        assertThat(view.getStockWindowEndDate()).isEqualTo("2026-01-09");
        assertThat(view.getStockKlineSource()).isEqualTo("Sina");
        assertThat(view.getStockPriceBasis()).isEqualTo("UNADJUSTED");
        var summary = AnalysisExcessReturnSummaryVO.fromVerifications(List.of(
                record("VERIFIED", null, detail), record("VERIFIED", BigDecimal.TEN, Map.of())));
        assertThat(summary.legacyCount()).isEqualTo(1);
        assertThat(summary.excludedCount()).isEqualTo(2);
        assertThat(summary.comparableCount()).isZero();
        assertThat(summary.avgExcessReturnPct()).isNull();
    }

    @Test
    void legacyReadPreservesOriginalValueAndDoesNotInventDates() {
        var legacy = record("VERIFIED", new BigDecimal("18"), Map.of("directionScore", 60));
        var view = AnalysisReturnComparisonVO.fromDetail(legacy.getDetail(), legacy.getStatus());
        assertThat(view.getComparisonStatus()).isEqualTo("LEGACY_UNKNOWN");
        assertThat(view.getStockWindowEndDate()).isNull();
        assertThat(legacy.getExcessReturnPct()).isEqualByComparingTo("18");
        assertThat(legacy.getDetail()).containsOnlyKeys("directionScore");
    }

    @Test
    void strictAverageExcludesLegacyMissingAndUnverifiedButIncludesRealZero() {
        var comparable = Map.<String, Object>of("calculationVersion", "ALIGNED_WINDOW_V2", "comparisonStatus", "COMPARABLE");
        var incompatible = Map.<String, Object>of("calculationVersion", "ALIGNED_WINDOW_V2", "comparisonStatus", "NOT_COMPARABLE");
        var summary = AnalysisExcessReturnSummaryVO.fromVerifications(List.of(
                record("VERIFIED", BigDecimal.ZERO, comparable),
                record("VERIFIED", new BigDecimal("10"), comparable),
                record("VERIFIED", null, comparable),
                record("VERIFIED", new BigDecimal("18"), Map.of()),
                record("VERIFIED", new BigDecimal("100"), incompatible),
                record("PENDING", new BigDecimal("100"), comparable)));
        assertThat(summary.comparableCount()).isEqualTo(2);
        assertThat(summary.excludedCount()).isEqualTo(3);
        assertThat(summary.legacyCount()).isEqualTo(1);
        assertThat(summary.avgExcessReturnPct()).isEqualByComparingTo("5");
    }

    @Test
    void noEligibleSamplesMeansNullAverage() {
        assertThat(AnalysisExcessReturnSummaryVO.fromVerifications(List.of()).avgExcessReturnPct()).isNull();
        var legacy = record("VERIFIED", BigDecimal.TEN, null);
        assertThat(AnalysisExcessReturnSummaryVO.fromVerifications(List.of(legacy)).avgExcessReturnPct()).isNull();
        assertThat(AnalysisReturnComparisonVO.fromDetail(null, "PENDING").getComparisonStatus()).isEqualTo("NOT_CALCULATED");
    }

    private AnalysisVerificationEntity record(String status, BigDecimal excess, Map<String, Object> detail) {
        return AnalysisVerificationEntity.builder().status(status).excessReturnPct(excess).detail(detail).build();
    }
}
