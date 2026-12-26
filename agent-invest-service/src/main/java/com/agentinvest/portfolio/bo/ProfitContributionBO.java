package com.agentinvest.portfolio.bo;

import java.math.BigDecimal;

/**
 * 收益贡献条目：单个持仓对组合总浮动盈亏的贡献。
 *
 * @param contributionRatio 贡献占比（百分比数值）；总浮动盈亏为 0 时为 null
 */
public record ProfitContributionBO(
        String stockCode,
        String stockName,
        BigDecimal floatingProfit,
        BigDecimal contributionRatio) {
}
