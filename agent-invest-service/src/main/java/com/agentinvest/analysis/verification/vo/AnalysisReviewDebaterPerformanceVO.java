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
public class AnalysisReviewDebaterPerformanceVO {

    private String debaterId;
    private String providerId;
    private String providerLabel;
    private String modelName;
    private int analysisCount;
    private int verifiedCount;
    private int adoptedCount;
    private int rejectedCount;
    private BigDecimal directionHitRate;
    private BigDecimal avgReturnPct;
    private BigDecimal avgScore;
    private boolean sampleWarning;
}
