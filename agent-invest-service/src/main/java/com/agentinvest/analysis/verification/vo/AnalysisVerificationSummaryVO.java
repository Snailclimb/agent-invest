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
public class AnalysisVerificationSummaryVO {

    private int total;

    private int verified;

    private BigDecimal directionHitRate;

    private BigDecimal targetHitRate;

    private BigDecimal avgReturnPct;

    private BigDecimal avgScore;

    private AnalysisExcessReturnSummaryVO excessReturnSummary;
}
