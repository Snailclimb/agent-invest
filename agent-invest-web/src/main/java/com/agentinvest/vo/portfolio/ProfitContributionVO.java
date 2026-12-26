package com.agentinvest.vo.portfolio;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 收益贡献条目视图对象
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProfitContributionVO {

    private String stockCode;

    private String stockName;

    /**
     * 浮动盈亏（带符号）
     */
    private BigDecimal floatingProfit;

    /**
     * 贡献占比（百分比数值）；总浮动盈亏为 0 时为 null
     */
    private BigDecimal contributionRatio;
}
