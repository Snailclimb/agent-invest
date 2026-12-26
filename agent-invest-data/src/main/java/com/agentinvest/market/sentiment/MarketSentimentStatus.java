package com.agentinvest.market.sentiment;

/**
 * 市场情绪快照可用状态。
 */
public enum MarketSentimentStatus {
    READY,
    WARMING_UP,
    CLOSED,
    PARTIAL,
    STALE,
    UNAVAILABLE
}
