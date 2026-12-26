package com.agentinvest.market.sentiment;

import java.io.Serializable;

/**
 * 市场情绪评分的标准化分量，取值范围为 [-1, 1]。
 * 未计算的分量以 {@code null} 表示，不能与中性值 0 混淆。
 * {@code limit} 是基于涨跌幅阈值的近似量，不是交易所精确涨跌停统计。
 */
public record MarketSentimentComponents(
        double breadth,
        double limit,
        Double averageChange,
        double extreme,
        Double trend
) implements Serializable {
}
