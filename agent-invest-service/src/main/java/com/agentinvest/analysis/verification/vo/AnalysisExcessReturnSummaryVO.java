package com.agentinvest.analysis.verification.vo;

import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** 分母只计可比且有值的已验证记录；缺值不按零收益计入。 */
public record AnalysisExcessReturnSummaryVO(
        int comparableCount, int excludedCount, int legacyCount, BigDecimal avgExcessReturnPct) {

    public static AnalysisExcessReturnSummaryVO fromVerifications(List<AnalysisVerificationEntity> records) {
        var verified = records.stream().filter(v -> "VERIFIED".equals(v.getStatus())).toList();
        var comparable = verified.stream().filter(v -> v.getExcessReturnPct() != null
                && v.getDetail() != null
                && "ALIGNED_WINDOW_V2".equals(v.getDetail().get("calculationVersion"))
                && "COMPARABLE".equals(v.getDetail().get("comparisonStatus"))).toList();
        int legacy = (int) verified.stream().filter(v -> v.getDetail() == null
                || !AnalysisReturnComparisonVO.hasWindowMetadata(v.getDetail().get("calculationVersion"))).count();
        BigDecimal average = comparable.isEmpty() ? null : comparable.stream()
                .map(AnalysisVerificationEntity::getExcessReturnPct).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(comparable.size()), 4, RoundingMode.HALF_UP);
        return new AnalysisExcessReturnSummaryVO(comparable.size(), verified.size() - comparable.size(), legacy, average);
    }
}
