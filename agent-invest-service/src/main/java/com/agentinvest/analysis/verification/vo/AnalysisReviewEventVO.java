package com.agentinvest.analysis.verification.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisReviewEventVO {

    private String sessionId;
    private String analysisTime;
    private String time;
    private String stockCode;
    private String stockName;
    private Long strategyId;
    private String strategyName;
    private String analysisMode;
    private AnalysisQualityVO qualityCheck;
    private String extractionStatus;
    private String extractionError;

    private String stance;
    private String action;
    private BigDecimal confidence;
    private Integer horizonDays;
    private BigDecimal entryPrice;
    private BigDecimal targetPrice;
    private BigDecimal stopLossPrice;
    private String coreThesis;
    private List<String> riskPoints;
    private List<String> watchPoints;
    private Map<String, Object> judgeDecision;
    private AnalysisReviewEvidenceVO evidenceCoverage;

    private String verificationStatus;
    private String verifiedAt;
    private BigDecimal closePrice;
    private BigDecimal maxPrice;
    private BigDecimal minPrice;
    private BigDecimal returnPct;
    private AnalysisReturnComparisonVO returnComparison;

    private BigDecimal benchmarkReturnPct;

    private BigDecimal excessReturnPct;

    private Boolean directionHit;
    private Boolean targetHit;
    private Boolean stopLossHit;
    private BigDecimal score;
}
