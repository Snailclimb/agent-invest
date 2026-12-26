package com.agentinvest.market.kline;

import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.PriceAdjustment;
import com.stock.crawler.model.VolumeUnit;

import java.time.LocalDate;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * K 线查询结果，保留数据来源和降级状态，避免调用方把陈旧缓存当作新鲜数据。
 * 使用缓存降级时，source 仍指缓存数据的来源，failureSource 指本次查询失败的数据源。
 */
public record KLineQueryResult(
        List<KLineData> data,
        boolean stale,
        String source,
        String outcome,
        LocalDate asOf,
        Instant fetchedAt,
        String cacheTier,
        String fallbackReason,
        String failureReason,
        Instant retryAt,
        String failureSource
) {

    private static final Set<String> RETRYABLE_OUTCOMES = Set.of(
            "timeout", "error", "interrupted", "rate_limited", "busy", "unavailable", "incompatible_basis");

    public KLineQueryResult(List<KLineData> data, boolean stale, String source, String outcome,
            LocalDate asOf, Instant fetchedAt, String cacheTier, String fallbackReason) {
        this(data, stale, source, outcome, asOf, fetchedAt, cacheTier, fallbackReason, null, null, null);
    }

    public KLineQueryResult withFailureDetails(String reason, Instant retryAt) {
        return withFailureDetails(null, reason, retryAt);
    }

    public KLineQueryResult withFailureDetails(String failedSource, String reason, Instant retryAt) {
        return new KLineQueryResult(data, stale, source, outcome, asOf, fetchedAt, cacheTier,
                fallbackReason, reason, retryAt, failedSource);
    }

    /** 兼容已有内部调用方；未知采集时间不伪造为当前时间。 */
    public KLineQueryResult(List<KLineData> data, boolean stale, String source, String outcome, LocalDate asOf) {
        this(data, stale, source, outcome, asOf, null, "unknown", null);
    }

    public KLineQueryResult {
        data = data == null ? List.of() : List.copyOf(data);
        source = source == null || source.isBlank() ? "unknown" : source;
        outcome = outcome == null || outcome.isBlank() ? "empty" : outcome;
        asOf = asOf != null ? asOf : latestDate(data);
    }

    public static KLineQueryResult fresh(List<KLineData> data, String source) {
        return new KLineQueryResult(data, false, source, "fresh", null);
    }

    public static KLineQueryResult stale(List<KLineData> data, String source) {
        return new KLineQueryResult(data, true, source, "stale", null);
    }

    public static KLineQueryResult fresh(List<KLineData> data, String source, Instant fetchedAt, String cacheTier) {
        return new KLineQueryResult(data, false, source, "fresh", null, fetchedAt, cacheTier, null);
    }

    public static KLineQueryResult stale(List<KLineData> data, String source, Instant fetchedAt, String reason) {
        return new KLineQueryResult(data, true, source, "stale", null, fetchedAt, "redis-stale", reason);
    }

    public static KLineQueryResult empty(String outcome) {
        return new KLineQueryResult(List.of(), false, "none", outcome, null);
    }

    public PriceAdjustment adjustment() {
        if (data.isEmpty()) return PriceAdjustment.UNKNOWN;
        PriceAdjustment first = data.getFirst().getAdjustment();
        return data.stream().allMatch(row -> row.getAdjustment() == first) ? first : PriceAdjustment.UNKNOWN;
    }

    public VolumeUnit volumeUnit() {
        if (data.isEmpty()) return VolumeUnit.UNKNOWN;
        VolumeUnit first = data.getFirst().getVolumeUnit();
        return data.stream().allMatch(row -> row.getVolumeUnit() == first) ? first : VolumeUnit.UNKNOWN;
    }

    public boolean comparableToQuotedPrice() {
        return adjustment() == PriceAdjustment.UNADJUSTED || adjustment() == PriceAdjustment.INDEX;
    }

    public boolean retryableFailure() {
        return data.isEmpty() && RETRYABLE_OUTCOMES.contains(outcome);
    }

    private static LocalDate latestDate(List<KLineData> data) {
        return data.stream()
                .map(KLineData::getDate)
                .filter(date -> date != null)
                .max(Comparator.naturalOrder())
                .orElse(null);
    }
}
