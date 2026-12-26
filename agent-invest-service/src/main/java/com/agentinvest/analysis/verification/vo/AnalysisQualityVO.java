package com.agentinvest.analysis.verification.vo;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 校验范围仅包含明确声明的行情字段，不代表全文或投资判断正确。 */
public record AnalysisQualityVO(String status, List<String> missingRoles, List<FactCheck> checks,
                                String modelAction, BigDecimal modelConfidence, boolean structuredActionAccepted) {
    private static final ObjectMapper JSON = new ObjectMapper();
    public AnalysisQualityVO {
        missingRoles = missingRoles == null ? List.of() : List.copyOf(missingRoles);
        checks = checks == null ? List.of() : List.copyOf(checks);
    }
    public record FactCheck(String field, String evidenceId, BigDecimal claimedValue,
                            BigDecimal evidenceValue, String status) {}

    public static AnalysisQualityVO fromSnapshot(Map<String, Object> snapshot) {
        Object raw = snapshot == null ? null : snapshot.get("qualityCheck");
        if (raw instanceof AnalysisQualityVO quality) return quality;
        if (raw instanceof Map<?, ?>) {
            try { return JSON.convertValue(raw, AnalysisQualityVO.class); }
            catch (IllegalArgumentException ignored) { return unverified(); }
        }
        return unverified();
    }

    public static AnalysisQualityVO unverified() {
        return new AnalysisQualityVO("UNVERIFIED", List.of(), List.of(), null, null, false);
    }
}
