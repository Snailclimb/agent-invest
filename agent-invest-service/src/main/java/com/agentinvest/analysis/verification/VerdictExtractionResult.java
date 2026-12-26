package com.agentinvest.analysis.verification;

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
public class VerdictExtractionResult {

    public static final String STATUS_SUCCESS = ExtractionStatus.SUCCESS.name();
    public static final String STATUS_PARTIAL = ExtractionStatus.PARTIAL.name();
    public static final String STATUS_FAILED = ExtractionStatus.FAILED.name();

    private List<?> quoteFacts;

    private String status;
    private String errorMessage;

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

    /**
     * Extraction status enum providing type-safe constants.
     * The legacy {@code STATUS_*} string constants delegate to {@link #name()}.
     */
    public enum ExtractionStatus {
        SUCCESS, PARTIAL, FAILED
    }
}
