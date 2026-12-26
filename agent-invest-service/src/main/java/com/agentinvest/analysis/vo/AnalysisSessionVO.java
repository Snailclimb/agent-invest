package com.agentinvest.analysis.vo;

import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureReason;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureDiagnosticsVO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 分析会话归档视图对象
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisSessionVO {

    private String id;

    private Long userId;

    private String stockCode;

    private String stockName;

    private Long strategyId;

    private String userQuery;

    private String sessionStatus;

    private String analysisMode;

    private Map<String, Object> outputs;

    private List<DebateRound> debateHistory;

    private LocalDateTime startedAt;

    private LocalDateTime completedAt;

    private LocalDateTime createdAt;

    private VerificationSummary verificationSummary;

    public record ReferenceQuote(String source, String quotedAt, String capturedAt, String evidenceId) {}

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class VerificationSummary {
        private com.agentinvest.analysis.verification.vo.AnalysisQualityVO qualityCheck;
        private ReferenceQuote referenceQuote;
        private String stance;
        private String action;
        private BigDecimal confidence;
        private Integer horizonDays;
        private BigDecimal entryPrice;
        private String extractionStatus;
        private String extractionError;
        private String verificationStatus;
        private AnalysisVerificationFailureReason failureReason;
        private AnalysisVerificationFailureDiagnosticsVO failureDiagnostics;
        private BigDecimal returnPct;
        private BigDecimal benchmarkReturnPct;
        private BigDecimal excessReturnPct;
        private com.agentinvest.analysis.verification.vo.AnalysisReturnComparisonVO returnComparison;
        private Boolean directionHit;
        private BigDecimal score;
    }
}
