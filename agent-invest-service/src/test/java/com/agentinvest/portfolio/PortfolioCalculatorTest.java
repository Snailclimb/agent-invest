package com.agentinvest.portfolio;

import com.agentinvest.portfolio.bo.PortfolioItemBO;
import com.agentinvest.portfolio.bo.PortfolioOverviewBO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PortfolioCalculator")
class PortfolioCalculatorTest {

    @Test
    @DisplayName("单票持仓：市值、成本、浮动盈亏、浮盈亏率、今日盈亏、仓位占比全部正确")
    void calculatesSingleHolding() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "12.50", "12.00", true)));

        assertThat(overview.getItems()).hasSize(1);
        PortfolioItemBO item = overview.getItems().getFirst();
        assertThat(item.isQuoteAvailable()).isTrue();
        assertThat(item.getPositionCost()).isEqualByComparingTo("10000.00");
        assertThat(item.getMarketValue()).isEqualByComparingTo("12500.00");
        assertThat(item.getFloatingProfit()).isEqualByComparingTo("2500.00");
        assertThat(item.getFloatingProfitRate()).isEqualByComparingTo("25.00");
        assertThat(item.getTodayProfit()).isEqualByComparingTo("500.00");
        assertThat(item.getPositionRatio()).isEqualByComparingTo("100.00");

        assertThat(overview.getTotalCost()).isEqualByComparingTo("10000.00");
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("12500.00");
        assertThat(overview.getFloatingProfit()).isEqualByComparingTo("2500.00");
        assertThat(overview.getFloatingProfitRate()).isEqualByComparingTo("25.00");
        assertThat(overview.getTodayProfit()).isEqualByComparingTo("500.00");
        assertThat(overview.getMaxPositionRatio()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("多票持仓：汇总指标与最大单票仓位正确，占比按四舍五入保留两位")
    void calculatesMultipleHoldings() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "12.00", "11.00", true),
                input("sz002594", "比亚迪", "20.00", 500L, "18.00", "19.00", true)));

        assertThat(overview.getTotalCost()).isEqualByComparingTo("20000.00");
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("21000.00");
        assertThat(overview.getFloatingProfit()).isEqualByComparingTo("1000.00");
        assertThat(overview.getFloatingProfitRate()).isEqualByComparingTo("5.00");
        assertThat(overview.getTodayProfit()).isEqualByComparingTo("500.00");

        PortfolioItemBO first = overview.getItems().get(0);
        PortfolioItemBO second = overview.getItems().get(1);
        assertThat(first.getPositionRatio()).isEqualByComparingTo("57.14");
        assertThat(second.getPositionRatio()).isEqualByComparingTo("42.86");
        assertThat(overview.getMaxPositionRatio()).isEqualByComparingTo("57.14");
    }

    @Test
    @DisplayName("部分行情缺失：该票标记不可用且字段为空，汇总口径统一为可用持仓，不可用成本单独披露")
    void skipsUnavailableQuote() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "12.00", "11.00", true),
                input("sz002594", "比亚迪", "20.00", 500L, null, null, false)));

        PortfolioItemBO unavailable = overview.getItems().get(1);
        assertThat(unavailable.isQuoteAvailable()).isFalse();
        assertThat(unavailable.getPositionCost()).isEqualByComparingTo("10000.00");
        assertThat(unavailable.getCurrentPrice()).isNull();
        assertThat(unavailable.getMarketValue()).isNull();
        assertThat(unavailable.getFloatingProfit()).isNull();
        assertThat(unavailable.getFloatingProfitRate()).isNull();
        assertThat(unavailable.getTodayProfit()).isNull();
        assertThat(unavailable.getPositionRatio()).isNull();

        // 汇总指标统一只统计行情可用的持仓，不可用持仓成本单独披露，口径一致
        assertThat(overview.getTotalCost()).isEqualByComparingTo("10000.00");
        assertThat(overview.getUnavailableCost()).isEqualByComparingTo("10000.00");
        assertThat(overview.getAvailableHoldingCount()).isEqualTo(1);
        assertThat(overview.getUnavailableHoldingCount()).isEqualTo(1);
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("12000.00");
        assertThat(overview.getFloatingProfit()).isEqualByComparingTo("2000.00");
        assertThat(overview.getFloatingProfitRate()).isEqualByComparingTo("20.00");
        assertThat(overview.getTodayProfit()).isEqualByComparingTo("1000.00");
        assertThat(overview.getMaxPositionRatio()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("全部行情缺失：汇总指标为 null，不可用成本覆盖全部持仓")
    void allQuotesUnavailable() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, null, null, false),
                input("sz002594", "比亚迪", "20.00", 500L, null, null, false)));

        assertThat(overview.getTotalCost()).isNull();
        assertThat(overview.getUnavailableCost()).isEqualByComparingTo("20000.00");
        assertThat(overview.getAvailableHoldingCount()).isEqualTo(0);
        assertThat(overview.getUnavailableHoldingCount()).isEqualTo(2);
        assertThat(overview.getTotalMarketValue()).isNull();
        assertThat(overview.getFloatingProfit()).isNull();
        assertThat(overview.getFloatingProfitRate()).isNull();
        assertThat(overview.getTodayProfit()).isNull();
        assertThat(overview.getMaxPositionRatio()).isNull();
        assertThat(overview.getTop3Concentration()).isNull();
        assertThat(overview.getHhi()).isNull();
        assertThat(overview.getProfitContributions()).isEmpty();
        assertThat(overview.getItems()).allSatisfy(item -> assertThat(item.isQuoteAvailable()).isFalse());
    }

    @Test
    @DisplayName("昨收缺失：今日盈亏为 null，其余指标正常")
    void missingPreCloseOnlySkipsTodayProfit() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "12.00", null, true)));

        PortfolioItemBO item = overview.getItems().getFirst();
        assertThat(item.getTodayProfit()).isNull();
        assertThat(item.getMarketValue()).isEqualByComparingTo("12000.00");
        assertThat(overview.getTodayProfit()).isNull();
        assertThat(overview.getFloatingProfit()).isEqualByComparingTo("2000.00");
    }

    @Test
    @DisplayName("部分昨收缺失：不发布只覆盖部分持仓的组合今日盈亏")
    void partialMissingPreCloseDoesNotPublishTodayProfit() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "12.00", "11.00", true),
                input("sz002594", "比亚迪", "20.00", 500L, "18.00", null, true)));

        assertThat(overview.getItems().getFirst().getTodayProfit()).isEqualByComparingTo("1000.00");
        assertThat(overview.getItems().get(1).getTodayProfit()).isNull();
        assertThat(overview.getTodayProfit()).isNull();
        assertThat(overview.getTotalMarketValue()).isEqualByComparingTo("21000.00");
    }

    @Test
    @DisplayName("空输入：明细为空，汇总指标为 null，不可用成本为 0")
    void emptyInput() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of());

        assertThat(overview.getItems()).isEmpty();
        assertThat(overview.getTotalCost()).isNull();
        assertThat(overview.getUnavailableCost()).isEqualByComparingTo("0.00");
        assertThat(overview.getAvailableHoldingCount()).isEqualTo(0);
        assertThat(overview.getUnavailableHoldingCount()).isEqualTo(0);
        assertThat(overview.getTotalMarketValue()).isNull();
        assertThat(overview.getFloatingProfit()).isNull();
        assertThat(overview.getFloatingProfitRate()).isNull();
        assertThat(overview.getTodayProfit()).isNull();
        assertThat(overview.getMaxPositionRatio()).isNull();
    }

    @Test
    @DisplayName("亏损持仓：浮盈亏与浮盈亏率为负数")
    void negativeProfit() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "8.00", "9.00", true)));

        assertThat(overview.getFloatingProfit()).isEqualByComparingTo("-2000.00");
        assertThat(overview.getFloatingProfitRate()).isEqualByComparingTo("-20.00");
        assertThat(overview.getTodayProfit()).isEqualByComparingTo("-1000.00");
    }

    @Test
    @DisplayName("收益贡献排行：按浮动盈亏降序，贡献占比正确")
    void profitContributionsSorted() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "12.00", "11.00", true),
                input("sz002594", "比亚迪", "20.00", 500L, "24.00", "20.00", true),
                input("sz300750", "宁德时代", "10.00", 1000L, "9.00", "10.00", true)));

        // 盈亏：A +2000，B +2000，C -1000；总计 +3000
        assertThat(overview.getProfitContributions()).hasSize(3);
        assertThat(overview.getProfitContributions().get(0).floatingProfit()).isEqualByComparingTo("2000.00");
        assertThat(overview.getProfitContributions().get(0).contributionRatio()).isEqualByComparingTo("66.67");
        assertThat(overview.getProfitContributions().get(2).stockCode()).isEqualTo("sz300750");
        assertThat(overview.getProfitContributions().get(2).floatingProfit()).isEqualByComparingTo("-1000.00");
        assertThat(overview.getProfitContributions().get(2).contributionRatio()).isEqualByComparingTo("-33.33");
    }

    @Test
    @DisplayName("总浮动盈亏为 0：贡献占比无法定义，置 null，排行仍按盈亏排序")
    void profitContributionsRatioNullWhenTotalZero() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "11.00", "10.00", true),
                input("sz002594", "比亚迪", "10.00", 1000L, "9.00", "10.00", true)));

        assertThat(overview.getFloatingProfit()).isEqualByComparingTo("0.00");
        assertThat(overview.getProfitContributions()).hasSize(2);
        assertThat(overview.getProfitContributions().get(0).floatingProfit()).isEqualByComparingTo("1000.00");
        assertThat(overview.getProfitContributions())
                .allSatisfy(c -> assertThat(c.contributionRatio()).isNull());
    }

    @Test
    @DisplayName("前三大持仓占比与 HHI：四票权重 40/30/20/10")
    void top3ConcentrationAndHhi() {
        // 成本价=现价，市值即 4000/3000/2000/1000
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600001", "股票A", "10.00", 400L, "10.00", "10.00", true),
                input("sh600002", "股票B", "10.00", 300L, "10.00", "10.00", true),
                input("sh600003", "股票C", "10.00", 200L, "10.00", "10.00", true),
                input("sh600004", "股票D", "10.00", 100L, "10.00", "10.00", true)));

        assertThat(overview.getTop3Concentration()).isEqualByComparingTo("90.00");
        // HHI = 40² + 30² + 20² + 10² = 3000
        assertThat(overview.getHhi()).isEqualByComparingTo("3000.00");
    }

    @Test
    @DisplayName("不足三只持仓：前三大占比为 100，单票 HHI 为 10000")
    void top3WithLessThanThreeHoldings() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600519", "贵州茅台", "10.00", 1000L, "12.00", "11.00", true)));

        assertThat(overview.getTop3Concentration()).isEqualByComparingTo("100.00");
        assertThat(overview.getHhi()).isEqualByComparingTo("10000.00");
    }

    @Test
    @DisplayName("同一股票五笔等额持仓：集中度按股票汇总，最大仓位 100、前三大 100、HHI 10000")
    void concentrationAggregatesLotsOfSameStock() {
        // 同股五笔代码写法不同，每笔市值 2000，合计 10000
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600001", "股票A", "10.00", 200L, "10.00", "10.00", true),
                input("600001.SH", "股票A", "10.00", 200L, "10.00", "10.00", true),
                input("600001", "股票A", "10.00", 200L, "10.00", "10.00", true),
                input("SH600001", "股票A", "10.00", 200L, "10.00", "10.00", true),
                input("600001.sh", "股票A", "10.00", 200L, "10.00", "10.00", true)));

        assertThat(overview.getMaxPositionRatio()).isEqualByComparingTo("100.00");
        assertThat(overview.getTop3Concentration()).isEqualByComparingTo("100.00");
        assertThat(overview.getHhi()).isEqualByComparingTo("10000.00");
        // 明细不合并：仍是五笔，逐笔仓位各 20
        assertThat(overview.getItems()).hasSize(5);
        assertThat(overview.getItems()).allSatisfy(item ->
                assertThat(item.getPositionRatio()).isEqualByComparingTo("20.00"));
    }

    @Test
    @DisplayName("同股多笔与其他股票交错：集中度按股票合计，逐笔代码、顺序和仓位保持原样，无报价不纳入")
    void concentrationMergesAliasesAndSkipsUnavailable() {
        // 市值 A 2000+2000、B 3000、C 2000、D 1000，合计 10000；最后一笔同股无报价，不纳入
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600001", "股票A", "10.00", 200L, "10.00", "10.00", true),
                input("sh600002", "股票B", "10.00", 300L, "10.00", "10.00", true),
                input("600001.SH", "股票A", "10.00", 200L, "10.00", "10.00", true),
                input("sh600003", "股票C", "10.00", 200L, "10.00", "10.00", true),
                input("sh600004", "股票D", "10.00", 100L, "10.00", "10.00", true),
                input("600001", "股票A", "10.00", 500L, null, null, false)));

        // 合并后权重 40/30/20/10：最大 40，前三大 40+30+20=90，HHI=1600+900+400+100=3000
        assertThat(overview.getMaxPositionRatio()).isEqualByComparingTo("40.00");
        assertThat(overview.getTop3Concentration()).isEqualByComparingTo("90.00");
        assertThat(overview.getHhi()).isEqualByComparingTo("3000.00");
        assertThat(overview.getAvailableHoldingCount()).isEqualTo(5);
        assertThat(overview.getUnavailableHoldingCount()).isEqualTo(1);

        assertThat(overview.getItems()).extracting(PortfolioItemBO::getStockCode)
                .containsExactly("sh600001", "sh600002", "600001.SH", "sh600003", "sh600004", "600001");
        assertThat(overview.getItems()).extracting(PortfolioItemBO::getPositionRatio)
                .containsExactly(new BigDecimal("20.00"), new BigDecimal("30.00"), new BigDecimal("20.00"),
                        new BigDecimal("20.00"), new BigDecimal("10.00"), null);
    }

    @Test
    @DisplayName("四位小数成本价与现价相等：中间计算不应因提前舍入产生虚假亏损")
    void keepsRawPrecisionUntilOutput() {
        PortfolioOverviewBO overview = PortfolioCalculator.calculate(List.of(
                input("sh600001", "股票A", "10.0050", 1L, "10.0050", "10.0050", true)));

        PortfolioItemBO item = overview.getItems().getFirst();
        assertThat(item.getPositionCost()).isEqualByComparingTo("10.01");
        assertThat(item.getMarketValue()).isEqualByComparingTo("10.01");
        assertThat(item.getFloatingProfit()).isEqualByComparingTo("0.00");
        assertThat(item.getFloatingProfitRate()).isEqualByComparingTo("0.00");
        assertThat(overview.getFloatingProfit()).isEqualByComparingTo("0.00");
        assertThat(overview.getFloatingProfitRate()).isEqualByComparingTo("0.00");
    }

    private PortfolioCalculator.HoldingQuoteInput input(
            String code, String name, String costPrice, Long volume,
            String currentPrice, String preClose, boolean available) {
        return new PortfolioCalculator.HoldingQuoteInput(
                code,
                name,
                new BigDecimal(costPrice),
                volume,
                currentPrice == null ? null : new BigDecimal(currentPrice),
                preClose == null ? null : new BigDecimal(preClose),
                available,
                false);
    }
}
