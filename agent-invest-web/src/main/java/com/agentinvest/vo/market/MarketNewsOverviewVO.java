package com.agentinvest.vo.market;

import java.time.Instant;
import java.util.List;

/** Lightweight cached news snapshot for the market overview. */
public record MarketNewsOverviewVO(
        String status,
        Instant asOf,
        List<MarketNewsItemVO> items) {
    public MarketNewsOverviewVO {
        items = items == null ? null : List.copyOf(items);
    }
}
