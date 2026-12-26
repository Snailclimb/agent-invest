package com.agentinvest.analysis.verification.vo;

/** Public failure categories derived from persisted diagnostics, including legacy retry failures. */
public enum AnalysisVerificationFailureReason {
    RATE_LIMITED,
    INCOMPATIBLE_BASIS,
    OTHER;

    public static AnalysisVerificationFailureReason from(String errorMessage) {
        if (errorMessage == null || errorMessage.isBlank()) return null;
        return switch (errorMessage) {
            case "kline query rate_limited", "kline query rate_limited after retry window" -> RATE_LIMITED;
            case "kline query incompatible_basis", "kline query incompatible_basis after retry window" -> INCOMPATIBLE_BASIS;
            default -> OTHER;
        };
    }
}
