package com.agentinvest.market.sentiment;

import java.io.Serializable;
import java.time.Instant;

/**
 * 对外输出的市场情绪快照。
 *
 * <p>{@code CLOSED}、{@code PARTIAL} 与 {@code STALE} 会保留最后已知分数以便诊断和观察，
 * 调用方必须同时检查 {@code status} 与 {@code asOf}；只有 {@code READY} 分数可作为实时结论。</p>
 */
public record MarketSentimentSnapshot(
        MarketSentimentStatus status,
        Integer score,
        String label,
        double confidence,
        Instant asOf,
        String source,
        String message,
        MarketSentimentComponents components,
        MarketLimitCounts limits
) implements Serializable {

    public MarketSentimentSnapshot(MarketSentimentStatus status, Integer score, String label,
            double confidence, Instant asOf, String source, String message, MarketSentimentComponents components) {
        this(status, score, label, confidence, asOf, source, message, components, null);
    }

    public MarketSentimentSnapshot withStatus(MarketSentimentStatus updatedStatus, String updatedMessage) {
        return new MarketSentimentSnapshot(
                updatedStatus, score, label, confidence, asOf, source, updatedMessage, components, limits);
    }

    public static MarketSentimentSnapshot unavailable(Instant asOf, String message) {
        return new MarketSentimentSnapshot(
                MarketSentimentStatus.UNAVAILABLE, null, null, 0D, asOf, null, message, null);
    }
}
