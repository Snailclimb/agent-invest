package com.agentinvest.analysis.verification.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisReviewVO {

    private String stockCode;
    private String stockName;
    private AnalysisReviewSummaryVO summary;
    private AnalysisReviewDistributionVO distributions;
    private List<AnalysisReviewPerformanceVO> strategySummaries;
    private List<AnalysisReviewPerformanceVO> analysisModeSummaries;
    private List<AnalysisReviewDebaterPerformanceVO> debateSummaries;
    private List<Map<String, Object>> kline;
    private List<AnalysisReviewEventVO> events;
}
