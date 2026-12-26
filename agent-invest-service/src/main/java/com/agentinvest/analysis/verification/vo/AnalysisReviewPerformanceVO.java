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
public class AnalysisReviewPerformanceVO {

    private String dimension;

    private String key;

    private String label;

    private int analysisCount;

    private int verifiedCount;

    private BigDecimal directionHitRate;

    private BigDecimal avgReturnPct;

    private BigDecimal avgScore;

    private boolean sampleWarning;
}
