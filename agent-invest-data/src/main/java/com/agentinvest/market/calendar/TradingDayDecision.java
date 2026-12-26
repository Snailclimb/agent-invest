package com.agentinvest.market.calendar;

import com.stock.crawler.model.TradingDayStatus;

import java.time.Instant;

/**
 * 供业务层消费的交易日判断结果。
 */
public record TradingDayDecision(
        TradingDayStatus status,
        String source,
        Instant fetchedAt
) {
}
