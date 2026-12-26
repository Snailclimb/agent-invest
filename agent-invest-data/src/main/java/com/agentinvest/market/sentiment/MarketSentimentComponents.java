package com.agentinvest.market.sentiment;

import java.io.Serializable;

/**
 * 市场情绪评分的标准化分量，取值范围为 [-1, 1]。
 * 未计算的分量以 {@code null} 表示，不能与中性值 0 混淆。
 * {@code limit} 优先使用同日封板池，回退到涨跌分布时由 limits.estimated 标识。
 */
public record MarketSentimentComponents(
        double breadth,
        double limit,
        Double averageChange,
        double extreme,
        Double trend
) implements Serializable {
}
