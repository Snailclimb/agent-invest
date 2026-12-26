package com.agentinvest.portfolio.bo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 持仓明细业务对象
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortfolioItemBO {

    private String stockCode;

    private String stockName;

    private BigDecimal costPrice;

    private Long volume;

    /**
     * 最新价；行情不可用时为 null
     */
    private BigDecimal currentPrice;

    /**
     * 持仓成本 = costPrice * volume
     */
    private BigDecimal positionCost;

    /**
     * 持仓市值 = currentPrice * volume；行情不可用时为 null
     */
    private BigDecimal marketValue;

    /**
     * 浮动盈亏 = marketValue - positionCost；行情不可用时为 null
     */
    private BigDecimal floatingProfit;

    /**
     * 浮盈亏率（百分比数值，如 5.25 表示 5.25%）；行情不可用时为 null
     */
    private BigDecimal floatingProfitRate;

    /**
     * 今日盈亏 = (currentPrice - preClose) * volume；行情或昨收缺失时为 null
     */
    private BigDecimal todayProfit;

    /**
     * 仓位占比（百分比数值，基于可用行情的持仓市值）；行情不可用时为 null
     */
    private BigDecimal positionRatio;

    /**
     * 行情是否可用；false 时市值、盈亏类字段为 null
     */
    private boolean quoteAvailable;

    /**
     * 行情是否为降级缓存数据（非交易时段的 stale 快照）
     */
    private boolean stale;
}
