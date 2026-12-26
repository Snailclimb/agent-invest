package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.portfolio.PortfolioService;
import com.agentinvest.portfolio.bo.PortfolioItemBO;
import com.agentinvest.portfolio.bo.PortfolioOverviewBO;
import com.agentinvest.portfolio.bo.ProfitContributionBO;
import com.agentinvest.vo.portfolio.PortfolioItemVO;
import com.agentinvest.vo.portfolio.PortfolioOverviewVO;
import com.agentinvest.vo.portfolio.PortfolioRiskDataVO;
import com.agentinvest.vo.portfolio.ProfitContributionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 持仓收益看板控制器（只读，不涉及交易）
 */
@RestController
@RequestMapping("/api/portfolio")
@RequiredArgsConstructor
public class PortfolioController {

    private final PortfolioService portfolioService;

    /**
     * 获取当前用户的持仓收益总览
     */
    @GetMapping("/overview")
    public Result<PortfolioOverviewVO> getOverview() {
        return Result.success(toVO(portfolioService.getOverview()));
    }

    private PortfolioOverviewVO toVO(PortfolioOverviewBO source) {
        return PortfolioOverviewVO.builder()
                .totalCost(source.getTotalCost())
                .totalMarketValue(source.getTotalMarketValue())
                .floatingProfit(source.getFloatingProfit())
                .floatingProfitRate(source.getFloatingProfitRate())
                .todayProfit(source.getTodayProfit())
                .maxPositionRatio(source.getMaxPositionRatio())
                .unavailableCost(source.getUnavailableCost())
                .availableHoldingCount(source.getAvailableHoldingCount())
                .unavailableHoldingCount(source.getUnavailableHoldingCount())
                .top3Concentration(source.getTop3Concentration())
                .hhi(source.getHhi())
                .profitContributions(source.getProfitContributions() == null ? null
                        : source.getProfitContributions().stream()
                                .map(this::toContributionVO)
                                .toList())
                .annualizedVolatility(source.getAnnualizedVolatility())
                .maxDrawdown(source.getMaxDrawdown())
                .var95(source.getVar95())
                .riskLevel(source.getRiskLevel())
                .riskTradingDays(source.getRiskTradingDays())
                .riskExcludedStockCodes(source.getRiskExcludedStockCodes())
                .riskEligibleHoldingCount(source.getRiskEligibleHoldingCount())
                .riskCoveredHoldingCount(source.getRiskCoveredHoldingCount())
                .riskCoverageRatio(source.getRiskCoverageRatio())
                .riskStaleStockCodes(source.getRiskStaleStockCodes())
                .riskAsOf(source.getRiskAsOf())
                .riskDataComplete(source.getRiskDataComplete())
                .riskLevelReasons(source.getRiskLevelReasons())
                .riskDataDetails(source.getRiskDataDetails() == null ? null
                        : source.getRiskDataDetails().stream().map(row -> new PortfolioRiskDataVO(
                                row.stockCode(), row.stockName(), row.status(), row.asOf(), row.fetchedAt(),
                                row.source(), row.cacheTier(), row.reason(), row.retryAt())).toList())
                .items(source.getItems() == null ? null : source.getItems().stream()
                        .map(this::toItemVO)
                        .toList())
                .build();
    }

    private ProfitContributionVO toContributionVO(ProfitContributionBO source) {
        return ProfitContributionVO.builder()
                .stockCode(source.stockCode())
                .stockName(source.stockName())
                .floatingProfit(source.floatingProfit())
                .contributionRatio(source.contributionRatio())
                .build();
    }

    private PortfolioItemVO toItemVO(PortfolioItemBO source) {
        return PortfolioItemVO.builder()
                .stockCode(source.getStockCode())
                .stockName(source.getStockName())
                .costPrice(source.getCostPrice())
                .volume(source.getVolume())
                .currentPrice(source.getCurrentPrice())
                .positionCost(source.getPositionCost())
                .marketValue(source.getMarketValue())
                .floatingProfit(source.getFloatingProfit())
                .floatingProfitRate(source.getFloatingProfitRate())
                .todayProfit(source.getTodayProfit())
                .positionRatio(source.getPositionRatio())
                .quoteAvailable(source.isQuoteAvailable())
                .stale(source.isStale())
                .build();
    }
}
