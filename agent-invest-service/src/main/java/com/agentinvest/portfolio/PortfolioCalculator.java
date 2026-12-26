package com.agentinvest.portfolio;

import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.portfolio.bo.PortfolioItemBO;
import com.agentinvest.portfolio.bo.PortfolioOverviewBO;
import com.agentinvest.portfolio.bo.ProfitContributionBO;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 持仓收益纯计算器：只依赖 BigDecimal 输入，不使用 double 算钱，便于单元测试。
 *
 * <p>汇总口径：所有汇总指标统一基于行情可用的持仓，避免部分行情缺失时
 * 总成本（全部持仓）与市值/盈亏（部分持仓）口径不一致。</p>
 *
 * <p>集中度口径：最大仓位、前三大占比和 HHI 按股票汇总，同一股票的多笔持仓
 * 先合计未舍入市值再计算权重；逐笔仓位占比与明细不合并。</p>
 */
public final class PortfolioCalculator {

    private static final int MONEY_SCALE = 2;
    private static final int RATE_SCALE = 2;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private PortfolioCalculator() {
    }

    /**
     * 单个持仓的行情输入。
     *
     * @param quoteAvailable 行情是否可用；为 false 时 currentPrice/previousClose 忽略
     */
    public record HoldingQuoteInput(
            String stockCode,
            String stockName,
            BigDecimal costPrice,
            Long volume,
            BigDecimal currentPrice,
            BigDecimal previousClose,
            boolean quoteAvailable,
            boolean stale) {
    }

    /**
     * 计算持仓总览。输入必须已通过有效性校验（costPrice &gt; 0 且 volume &gt; 0）。
     */
    public static PortfolioOverviewBO calculate(List<HoldingQuoteInput> inputs) {
        List<HoldingQuoteInput> holdings = inputs == null ? List.of() : inputs;
        List<PortfolioItemBO> items = new ArrayList<>(holdings.size());
        List<CalculatedHolding> calculatedHoldings = new ArrayList<>(holdings.size());

        BigDecimal totalCost = BigDecimal.ZERO;
        BigDecimal totalMarketValue = BigDecimal.ZERO;
        BigDecimal floatingProfit = BigDecimal.ZERO;
        BigDecimal todayProfit = BigDecimal.ZERO;
        BigDecimal unavailableCost = BigDecimal.ZERO;
        boolean hasAvailable = false;
        boolean todayProfitComplete = true;

        for (HoldingQuoteInput input : holdings) {
            BigDecimal volume = BigDecimal.valueOf(input.volume());
            BigDecimal rawPositionCost = input.costPrice().multiply(volume);

            PortfolioItemBO item = PortfolioItemBO.builder()
                    .stockCode(input.stockCode())
                    .stockName(input.stockName())
                    .costPrice(input.costPrice())
                    .volume(input.volume())
                    .positionCost(scaleMoney(rawPositionCost))
                    .quoteAvailable(input.quoteAvailable())
                    .stale(input.stale())
                    .build();
            BigDecimal rawMarketValue = null;
            BigDecimal rawItemProfit = null;

            if (input.quoteAvailable() && input.currentPrice() != null) {
                hasAvailable = true;
                totalCost = totalCost.add(rawPositionCost);

                rawMarketValue = input.currentPrice().multiply(volume);
                rawItemProfit = rawMarketValue.subtract(rawPositionCost);
                totalMarketValue = totalMarketValue.add(rawMarketValue);
                floatingProfit = floatingProfit.add(rawItemProfit);

                item.setCurrentPrice(input.currentPrice());
                item.setMarketValue(scaleMoney(rawMarketValue));
                item.setFloatingProfit(scaleMoney(rawItemProfit));
                item.setFloatingProfitRate(scaleRate(
                        rawItemProfit.multiply(HUNDRED)
                                .divide(rawPositionCost, 6, RoundingMode.HALF_UP)));

                if (input.previousClose() != null) {
                    BigDecimal itemTodayProfit = input.currentPrice()
                            .subtract(input.previousClose())
                            .multiply(volume);
                    todayProfit = todayProfit.add(itemTodayProfit);
                    item.setTodayProfit(scaleMoney(itemTodayProfit));
                } else {
                    todayProfitComplete = false;
                }
            } else {
                unavailableCost = unavailableCost.add(rawPositionCost);
            }
            items.add(item);
            calculatedHoldings.add(new CalculatedHolding(item, rawMarketValue, rawItemProfit));
        }

        // 第二遍：总市值得出后回填逐笔仓位占比，并计算集中度与收益贡献
        BigDecimal maxPositionRatio = null;
        BigDecimal top3Concentration = null;
        BigDecimal hhi = null;
        List<ProfitContributionBO> contributions = List.of();
        if (hasAvailable && totalMarketValue.compareTo(BigDecimal.ZERO) > 0) {
            // 集中度按股票汇总：同一股票的多笔持仓（代码写法可能不同）先合计未舍入市值，
            // 避免被当成多只股票而低估集中度；逐笔仓位占比仍按单笔计算
            Map<String, BigDecimal> stockMarketValues = new LinkedHashMap<>();
            for (CalculatedHolding holding : calculatedHoldings) {
                if (holding.rawMarketValue() == null) {
                    continue;
                }
                holding.item().setPositionRatio(
                        scaleRate(weightOf(holding.rawMarketValue(), totalMarketValue)));
                stockMarketValues.merge(
                        StockCodeNormalizer.normalizeStockCode(holding.item().getStockCode()),
                        holding.rawMarketValue(),
                        BigDecimal::add);
            }
            List<BigDecimal> stockWeights = new ArrayList<>(stockMarketValues.size());
            for (BigDecimal marketValue : stockMarketValues.values()) {
                stockWeights.add(weightOf(marketValue, totalMarketValue));
            }
            maxPositionRatio = scaleRate(Collections.max(stockWeights));
            top3Concentration = scaleRate(stockWeights.stream()
                    .sorted(Comparator.reverseOrder())
                    .limit(3)
                    .reduce(BigDecimal.ZERO, BigDecimal::add));
            hhi = scaleRate(stockWeights.stream()
                    .map(w -> w.multiply(w))
                    .reduce(BigDecimal.ZERO, BigDecimal::add));
            contributions = buildContributions(calculatedHoldings, floatingProfit);
        }

        int availableCount = 0;
        int unavailableCount = 0;
        for (PortfolioItemBO item : items) {
            if (item.isQuoteAvailable()) {
                availableCount++;
            } else {
                unavailableCount++;
            }
        }

        return PortfolioOverviewBO.builder()
                .totalCost(hasAvailable ? scaleMoney(totalCost) : null)
                .totalMarketValue(hasAvailable ? scaleMoney(totalMarketValue) : null)
                .floatingProfit(hasAvailable ? scaleMoney(floatingProfit) : null)
                .floatingProfitRate(hasAvailable && totalCost.compareTo(BigDecimal.ZERO) > 0
                        ? scaleRate(floatingProfit.multiply(HUNDRED).divide(totalCost, 6, RoundingMode.HALF_UP))
                        : null)
                .todayProfit(hasAvailable && todayProfitComplete ? scaleMoney(todayProfit) : null)
                .maxPositionRatio(maxPositionRatio)
                .unavailableCost(scaleMoney(unavailableCost))
                .availableHoldingCount(availableCount)
                .unavailableHoldingCount(unavailableCount)
                .top3Concentration(top3Concentration)
                .hhi(hhi)
                .profitContributions(contributions)
                .items(items)
                .build();
    }

    /**
     * 收益贡献排行：按浮动盈亏降序；总浮动盈亏为 0 时占比无法定义，置 null。
     */
    private static List<ProfitContributionBO> buildContributions(
            List<CalculatedHolding> holdings, BigDecimal totalFloatingProfit) {
        boolean ratioDefined = totalFloatingProfit.compareTo(BigDecimal.ZERO) != 0;
        return holdings.stream()
                .filter(holding -> holding.rawFloatingProfit() != null)
                .map(holding -> new ProfitContributionBO(
                        holding.item().getStockCode(),
                        holding.item().getStockName(),
                        scaleMoney(holding.rawFloatingProfit()),
                        ratioDefined
                                ? scaleRate(holding.rawFloatingProfit()
                                        .multiply(HUNDRED)
                                        .divide(totalFloatingProfit, 6, RoundingMode.HALF_UP))
                                : null))
                .sorted(Comparator.comparing(ProfitContributionBO::floatingProfit).reversed())
                .toList();
    }

    private record CalculatedHolding(
            PortfolioItemBO item,
            BigDecimal rawMarketValue,
            BigDecimal rawFloatingProfit) {
    }

    /**
     * 权重（%）：市值 / 总市值 × 100，保留 6 位小数，供输出前继续参与集中度计算。
     */
    private static BigDecimal weightOf(BigDecimal marketValue, BigDecimal totalMarketValue) {
        return marketValue.multiply(HUNDRED).divide(totalMarketValue, 6, RoundingMode.HALF_UP);
    }

    private static BigDecimal scaleMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal scaleRate(BigDecimal value) {
        return value.setScale(RATE_SCALE, RoundingMode.HALF_UP);
    }
}
