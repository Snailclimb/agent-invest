package com.agentinvest.alert;

import com.stock.crawler.model.TechnicalIndicators;

import java.math.BigDecimal;

public record IndicatorSnapshot(
        BigDecimal macdDif,
        BigDecimal macdDea,
        BigDecimal rsi6,
        BigDecimal ma5,
        BigDecimal ma10,
        BigDecimal kdjK,
        BigDecimal kdjD,
        BigDecimal kdjJ,
        BigDecimal bollUpper,
        BigDecimal bollMiddle,
        BigDecimal bollLower,
        BigDecimal close
) {
    public static IndicatorSnapshot from(TechnicalIndicators indicators, BigDecimal closePrice) {
        return new IndicatorSnapshot(
                indicators.getMacdDif(),
                indicators.getMacdDea(),
                indicators.getRsi6(),
                indicators.getMa5(),
                indicators.getMa10(),
                indicators.getKdjK(),
                indicators.getKdjD(),
                indicators.getKdjJ(),
                indicators.getBollUpper(),
                indicators.getBollMiddle(),
                indicators.getBollLower(),
                closePrice
        );
    }
}
