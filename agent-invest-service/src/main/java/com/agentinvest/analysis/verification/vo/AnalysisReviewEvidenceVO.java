package com.agentinvest.analysis.verification.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisReviewEvidenceVO {

    private String snapshotAt;
    private String dataAsOf;
    private String quoteTime;
    private String klineStartDate;
    private String klineEndDate;
    private Integer klineCount;
    private String researchFreshnessLevel;
    private String researcherFreshnessSummary;
    private String sentimentDataStatus;
    private Integer researchReportCount;
    private String researchReportStartDate;
    private String researchReportEndDate;
    private Integer gubaPostCount;
    private String gubaPostStartTime;
    private String gubaPostEndTime;
}
