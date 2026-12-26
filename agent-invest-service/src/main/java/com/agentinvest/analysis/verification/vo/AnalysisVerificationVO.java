package com.agentinvest.analysis.verification.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisVerificationVO {

    private Long id;

    private String sessionId;

    private String stockCode;

    private String status;

    private LocalDateTime verifyAt;

    private LocalDateTime verifiedAt;

    private BigDecimal entryPrice;

    private BigDecimal closePrice;

    private BigDecimal maxPrice;

    private BigDecimal minPrice;

    private BigDecimal returnPct;

    private BigDecimal benchmarkReturnPct;

    private BigDecimal excessReturnPct;

    private Boolean directionHit;

    private Boolean targetHit;

    private Boolean stopLossHit;

    private BigDecimal score;

    private AnalysisReturnComparisonVO returnComparison;

    private String errorMessage;

    private AnalysisVerificationFailureReason failureReason;

    private AnalysisVerificationFailureDiagnosticsVO failureDiagnostics;
}
