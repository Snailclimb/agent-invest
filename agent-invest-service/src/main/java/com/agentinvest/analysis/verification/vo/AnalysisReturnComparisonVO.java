package com.agentinvest.analysis.verification.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/** 收益口径的公开白名单视图，旧记录只标记未知，不回写或推测元数据。 */
@Data
@Builder
public class AnalysisReturnComparisonVO {

    private String calculationVersion;
    private String comparisonStatus;
    private String comparisonReason;
    private String comparisonReasonCode;
    private String comparisonBasis;
    private String analysisDate;
    private String stockWindowStartDate;
    private String stockWindowEndDate;
    private String referencePriceTime;
    private String referenceCapturedAt;
    private String referencePriceSource;
    private String referencePriceBasis;
    private String stockKlineSource;
    private String stockPriceBasis;
    private String benchmarkStockCode;
    private String benchmarkStartDate;
    private String benchmarkEndDate;
    private String benchmarkKlineSource;
    private String benchmarkUnavailableReason;

    public static AnalysisReturnComparisonVO fromDetail(Map<String, Object> detail, String status) {
        Map<String, Object> data = detail == null ? Map.of() : detail;
        if (!hasWindowMetadata(data.get("calculationVersion"))) {
            boolean verified = "VERIFIED".equals(status);
            return builder().calculationVersion("LEGACY_UNKNOWN")
                    .comparisonStatus(verified ? "LEGACY_UNKNOWN" : "NOT_CALCULATED")
                    .comparisonReason(verified ? "旧记录未保存可核对的窗口和价格口径，原值保留，不纳入严格超额统计。"
                            : "验证尚未完成，暂无收益比较口径。")
                    .build();
        }
        return builder()
                .calculationVersion(text(data, "calculationVersion"))
                .comparisonStatus(text(data, "comparisonStatus"))
                .comparisonReason(text(data, "comparisonReason"))
                .comparisonReasonCode(text(data, "comparisonReasonCode"))
                .comparisonBasis(text(data, "comparisonBasis"))
                .analysisDate(text(data, "analysisDate"))
                .stockWindowStartDate(text(data, "stockWindowStartDate"))
                .stockWindowEndDate(text(data, "stockWindowEndDate"))
                .referencePriceTime(text(data, "referencePriceTime"))
                .referenceCapturedAt(text(data, "referenceCapturedAt"))
                .referencePriceSource(text(data, "referencePriceSource"))
                .referencePriceBasis(text(data, "referencePriceBasis"))
                .stockKlineSource(text(data, "stockKlineSource"))
                .stockPriceBasis(text(data, "stockPriceBasis"))
                .benchmarkStockCode(text(data, "benchmarkStockCode"))
                .benchmarkStartDate(text(data, "benchmarkStartDate"))
                .benchmarkEndDate(text(data, "benchmarkEndDate"))
                .benchmarkKlineSource(text(data, "benchmarkKlineSource"))
                .benchmarkUnavailableReason(text(data, "benchmarkUnavailableReason"))
                .build();
    }

    /** V3 retains auditable window metadata, but does not establish strict excess-return comparability. */
    static boolean hasWindowMetadata(Object version) {
        return "ALIGNED_WINDOW_V2".equals(version) || "ALIGNED_UNADJUSTED_WINDOW_V3".equals(version);
    }

    private static String text(Map<String, Object> data, String key) {
        return data.get(key) instanceof String value ? value : null;
    }
}
