package com.agentinvest.analysis.verification.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisVerdictVO {

    private String sessionId;

    private String stockCode;

    private String stockName;

    private Long strategyId;

    private String analysisMode;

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

    private String extractionStatus;
}
