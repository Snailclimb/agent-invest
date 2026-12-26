package com.agentinvest.vo.portfolio;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 持仓明细视图对象
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortfolioItemVO {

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
     * 持仓市值；行情不可用时为 null
     */
    private BigDecimal marketValue;

    /**
     * 浮动盈亏；行情不可用时为 null
     */
    private BigDecimal floatingProfit;

    /**
     * 浮盈亏率（百分比数值，如 5.25 表示 5.25%）；行情不可用时为 null
     */
    private BigDecimal floatingProfitRate;

    /**
     * 今日盈亏；行情或昨收缺失时为 null
     */
    private BigDecimal todayProfit;

    /**
     * 仓位占比（百分比数值）；行情不可用时为 null
     */
    private BigDecimal positionRatio;

    /**
     * 行情是否可用；false 时市值、盈亏类字段为 null
     */
    private boolean quoteAvailable;

    /**
     * 行情是否为降级缓存数据
     */
    private boolean stale;
}
