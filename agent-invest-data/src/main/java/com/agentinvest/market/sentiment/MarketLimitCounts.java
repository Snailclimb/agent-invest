package com.agentinvest.market.sentiment;

import com.agentinvest.market.calendar.MarketSessionService;
import com.stock.crawler.model.MarketBreadthSnapshot;
import com.stock.crawler.model.MarketLimitPools;

import java.io.Serializable;
import java.time.Instant;
import java.time.LocalDate;

/** 评分采用的家数和同一轮广度估算值。名单只在展开明细时读取。 */
public record MarketLimitCounts(LocalDate tradeDate, Instant sampledAt, String source, boolean estimated,
                                int up, int down, int distributionUp, int distributionDown) implements Serializable {

    static MarketLimitCounts estimate(MarketBreadthSnapshot breadth, Instant now) {
        Instant asOf = breadth.getAsOf() == null ? now : breadth.getAsOf();
        return new MarketLimitCounts(asOf.atZone(MarketSessionService.MARKET_ZONE).toLocalDate(), asOf,
                "eastmoney-distribution", true, breadth.getLimitUpCount(), breadth.getLimitDownCount(),
                breadth.getLimitUpCount(), breadth.getLimitDownCount());
    }

    static MarketLimitCounts fromPools(MarketBreadthSnapshot breadth, MarketLimitPools pools) {
        return new MarketLimitCounts(pools.tradeDate(), pools.sampledAt(), "eastmoney-limit-pools", false,
                pools.up().size(), pools.down().size(), breadth.getLimitUpCount(), breadth.getLimitDownCount());
    }
}
