package com.agentinvest.analysis.verification.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisReviewSummaryVO {

    private int analysisCount;
    private int verifiedCount;
    private int pendingCount;
    private BigDecimal directionHitRate;
    private BigDecimal targetHitRate;
    private BigDecimal avgReturnPct;
    private BigDecimal avgScore;

    private AnalysisExcessReturnSummaryVO excessReturnSummary;
    private String latestStance;
    private String latestAction;
    private BigDecimal latestConfidence;
    private boolean sampleWarning;
}
