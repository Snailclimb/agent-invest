package com.agentinvest.vo.market;

import com.stock.crawler.model.MarketLimitPools;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record MarketLimitPoolsVO(LocalDate tradeDate, Instant sampledAt, List<Row> up, List<Row> down) {
    public static MarketLimitPoolsVO from(MarketLimitPools pools) {
        if (pools == null) return null;
        return new MarketLimitPoolsVO(pools.tradeDate(), pools.sampledAt(),
                pools.up().stream().map(Row::from).toList(), pools.down().stream().map(Row::from).toList());
    }

    public record Row(String code, String name, BigDecimal sealedAmount, int consecutiveDays) {
        static Row from(MarketLimitPools.Entry entry) {
            return new Row(entry.code(), entry.name(), entry.sealedAmount(), entry.consecutiveDays());
        }
    }
}
