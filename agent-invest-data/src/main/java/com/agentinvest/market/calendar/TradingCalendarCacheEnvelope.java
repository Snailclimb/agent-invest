package com.agentinvest.market.calendar;

import com.stock.crawler.model.TradingCalendarSnapshot;

import java.io.Serializable;
import java.time.Instant;

/**
 * Redis 中持久化的交易日历缓存信封。
 */
public record TradingCalendarCacheEnvelope(
        int schemaVersion,
        TradingCalendarSnapshot snapshot,
        String source,
        Instant fetchedAt
) implements Serializable {
}
