package com.agentinvest.portfolio.bo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 持仓收益总览业务对象。
 *
 * <p>汇总口径：所有汇总指标统一基于行情可用的持仓；
 * 行情不可用持仓通过 {@link #unavailableCost} / {@link #unavailableHoldingCount} 单独披露。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortfolioOverviewBO {

    /**
     * 总成本（行情可用持仓）；无可用行情时为 null
     */
    private BigDecimal totalCost;

    /**
     * 总市值（行情可用持仓）；无可用行情时为 null
     */
    private BigDecimal totalMarketValue;

    /**
     * 浮动盈亏（行情可用持仓）；无可用行情时为 null
     */
    private BigDecimal floatingProfit;

    /**
     * 浮盈亏率（百分比数值）；无可用行情时为 null
     */
    private BigDecimal floatingProfitRate;

    /**
     * 今日盈亏（仅汇总可计算的持仓）；无可计算持仓时为 null
     */
    private BigDecimal todayProfit;

    /**
     * 最大单票仓位（百分比数值）；无可用行情时为 null
     */
    private BigDecimal maxPositionRatio;

    /**
     * 行情不可用持仓的成本之和；无不可用持仓时为 0
     */
    private BigDecimal unavailableCost;

    /**
     * 行情可用持仓数量
     */
    private Integer availableHoldingCount;

    /**
     * 行情不可用持仓数量
     */
    private Integer unavailableHoldingCount;

    /**
     * 前三大持仓占比（百分比数值）；无可用行情时为 null
     */
    private BigDecimal top3Concentration;

    /**
     * HHI 集中度（0-10000，赫芬达尔指数，权重按百分比计）；无可用行情时为 null
     */
    private BigDecimal hhi;

    /**
     * 收益贡献排行（按浮动盈亏降序，仅行情可用持仓）
     */
    private List<ProfitContributionBO> profitContributions;

    /**
     * 组合年化波动率（百分比数值，基于最近 60 个交易日）；数据不足时为 null
     */
    private BigDecimal annualizedVolatility;

    /**
     * 最大回撤（正数百分比幅度）；数据不足时为 null
     */
    private BigDecimal maxDrawdown;

    /**
     * 历史法 VaR 95%（正数百分比，单日损失幅度）；数据不足时为 null
     */
    private BigDecimal var95;

    /**
     * 风险等级（LOW/MEDIUM/HIGH）；波动率不足但 HHI 达到高风险阈值时仍为 HIGH
     */
    private String riskLevel;

    /**
     * 参与风险计算的交易日数量
     */
    private Integer riskTradingDays;

    /**
     * K 线获取失败或无数据、未参与风险计算的股票代码
     */
    private List<String> riskExcludedStockCodes;

    /**
     * 需要参与历史风险计算的有效持仓数量
     */
    private Integer riskEligibleHoldingCount;

    /**
     * 实际取得可用 K 线并参与风险计算的持仓数量
     */
    private Integer riskCoveredHoldingCount;

    /**
     * 历史风险覆盖率（按持仓笔数计算的百分比）；无有效持仓时为 null
     */
    private BigDecimal riskCoverageRatio;

    /**
     * 使用了陈旧降级 K 线的股票代码
     */
    private List<String> riskStaleStockCodes;

    /**
     * 风险序列最早的数据截止日；无可用 K 线时为 null
     */
    private LocalDate riskAsOf;

    /**
     * K 线、实时行情与陈旧状态是否满足发布 LOW/MEDIUM 风险等级的条件
     */
    private Boolean riskDataComplete;

    /** 每个有效持仓的历史数据质量，包含失败和被排除的持仓。 */
    private List<PortfolioRiskDataBO> riskDataDetails;

    /** 高风险依据，由同一风险计算规则产生，前端不复制阈值。 */
    private List<String> riskLevelReasons;

    /**
     * 持仓明细
     */
    private List<PortfolioItemBO> items;
}
