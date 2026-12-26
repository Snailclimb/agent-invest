package com.agentinvest.analysis.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Lightweight analysis-session summary used by overview surfaces. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisSessionSummaryVO {

    private String id;
    private String stockCode;
    private String stockName;
    private String userQuery;
    private String sessionStatus;
    private LocalDateTime createdAt;
}
