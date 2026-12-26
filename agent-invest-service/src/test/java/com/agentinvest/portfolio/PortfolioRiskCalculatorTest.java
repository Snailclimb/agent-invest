package com.agentinvest.portfolio;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@DisplayName("PortfolioRiskCalculator")
class PortfolioRiskCalculatorTest {

    private static final LocalDate BASE_DATE = LocalDate.of(2026, 1, 5);
    private static final int DAYS = 25;

    @Test
    @DisplayName("价格恒定：年化波动率、最大回撤、VaR 均为 0")
    void flatSeriesHasZeroRisk() {
        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, constantCloses(DAYS, "100"))));

        assertThat(metrics.tradingDays()).isEqualTo(DAYS);
        assertThat(metrics.annualizedVolatility()).isEqualByComparingTo("0.00");
        assertThat(metrics.maxDrawdown()).isEqualByComparingTo("0.00");
        assertThat(metrics.var95()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("交替 ±1% 收益：年化波动率约 16.28%")
    void alternatingReturnsVolatility() {
        // 构造收益精确交替 +1% / -1% 的收盘价序列（21 天 20 个收益样本）
        NavigableMap<LocalDate, BigDecimal> closes = new TreeMap<>();
        MathContext mc = new MathContext(16, RoundingMode.HALF_UP);
        BigDecimal price = new BigDecimal("100");
        BigDecimal step = new BigDecimal("1.01");
        for (int i = 0; i < 21; i++) {
            closes.put(BASE_DATE.plusDays(i), price);
            price = i % 2 == 0 ? price.multiply(step) : price.divide(step, mc);
        }
        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, closes)));

        // 收益为 +1% 与 -0.9901%（÷1.01）交替，样本方差 ≈ 1.0423e-4，
        // 年化 = std×√252 ≈ 16.21%
        assertThat(metrics.annualizedVolatility())
                .isCloseTo(new BigDecimal("16.21"), within(new BigDecimal("0.02")));
    }

    @Test
    @DisplayName("最大回撤：峰值 120 跌至 96，回撤 20%")
    void maxDrawdownComputed() {
        NavigableMap<LocalDate, BigDecimal> closes = constantCloses(DAYS, "100");
        closes.put(BASE_DATE.plusDays(10), new BigDecimal("120"));
        closes.put(BASE_DATE.plusDays(14), new BigDecimal("96"));

        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, closes)));

        assertThat(metrics.maxDrawdown()).isEqualByComparingTo("20.00");
    }

    @Test
    @DisplayName("历史 VaR 95%：20 个收益样本中单日最差 -5%，VaR 为 5%")
    void historicalVar95UsesWorstFifthPercentile() {
        // 21 天收盘价：前 10 天 100，之后 11 天 95。20 个收益样本中仅 1 个 -5%，
        // rank = ceil(0.05×20) = 1，取最差收益 -5%
        NavigableMap<LocalDate, BigDecimal> closes = new TreeMap<>();
        for (int i = 0; i < 21; i++) {
            closes.put(BASE_DATE.plusDays(i), new BigDecimal(i < 10 ? "100" : "95"));
        }
        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, closes)));

        assertThat(metrics.var95()).isEqualByComparingTo("5.00");
    }

    @Test
    @DisplayName("停牌处理：中间无 K 线的股票前向填充最近收盘价，不产生虚假回撤")
    void suspensionForwardFilled() {
        NavigableMap<LocalDate, BigDecimal> normal = constantCloses(DAYS, "100");
        NavigableMap<LocalDate, BigDecimal> suspended = new TreeMap<>();
        suspended.put(BASE_DATE, new BigDecimal("50"));
        suspended.put(BASE_DATE.plusDays(DAYS - 1), new BigDecimal("50"));

        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, normal),
                series("sz002594", 200L, suspended)));

        assertThat(metrics.tradingDays()).isEqualTo(DAYS);
        assertThat(metrics.annualizedVolatility()).isEqualByComparingTo("0.00");
        assertThat(metrics.maxDrawdown()).isEqualByComparingTo("0.00");
        assertThat(metrics.var95()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("不同上市起点：只使用所有股票都有历史价格的共同区间")
    void usesCommonStartDateWithoutFutureBackfill() {
        NavigableMap<LocalDate, BigDecimal> established = constantCloses(31, "100");
        NavigableMap<LocalDate, BigDecimal> recentlyListed = new TreeMap<>();
        for (int i = 10; i < 31; i++) {
            recentlyListed.put(BASE_DATE.plusDays(i), new BigDecimal("50"));
        }

        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, established),
                series("sz001234", 200L, recentlyListed)));

        assertThat(metrics.tradingDays()).isEqualTo(21);
        assertThat(metrics.annualizedVolatility()).isEqualByComparingTo("0.00");
        assertThat(metrics.maxDrawdown()).isEqualByComparingTo("0.00");
        assertThat(metrics.var95()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("数据不足：少于 21 个交易日时指标为 null，返回实际交易日数")
    void insufficientTradingDays() {
        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, constantCloses(10, "100"))));

        assertThat(metrics.tradingDays()).isEqualTo(10);
        assertThat(metrics.annualizedVolatility()).isNull();
        assertThat(metrics.maxDrawdown()).isNull();
        assertThat(metrics.var95()).isNull();
    }

    @Test
    @DisplayName("窗口裁剪：超过 60 个交易日只保留最近 60 个")
    void trimsToRecent60TradingDays() {
        PortfolioRiskCalculator.RiskMetrics metrics = PortfolioRiskCalculator.calculate(List.of(
                series("sh600519", 100L, constantCloses(80, "100"))));

        assertThat(metrics.tradingDays()).isEqualTo(60);
    }

    @Test
    @DisplayName("风险等级规则：阈值边界正确")
    void riskLevelThresholds() {
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(null, new BigDecimal("100"))).isNull();
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(null, new BigDecimal("2500")))
                .isEqualTo("HIGH");
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(new BigDecimal("35"), new BigDecimal("100")))
                .isEqualTo("HIGH");
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(new BigDecimal("34.99"), new BigDecimal("2500")))
                .isEqualTo("HIGH");
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(new BigDecimal("19.99"), new BigDecimal("1499")))
                .isEqualTo("LOW");
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(new BigDecimal("20"), new BigDecimal("1500")))
                .isEqualTo("MEDIUM");
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(new BigDecimal("25"), new BigDecimal("1000")))
                .isEqualTo("MEDIUM");
    }

    @Test
    @DisplayName("覆盖不完整时只保留可确认的高风险，不发布 LOW/MEDIUM")
    void incompleteCoverageSuppressesLowAndMedium() {
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(
                new BigDecimal("10"), new BigDecimal("1000"), true, false)).isNull();
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(
                new BigDecimal("25"), new BigDecimal("1000"), true, false)).isNull();
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(
                new BigDecimal("35"), new BigDecimal("1000"), true, false)).isEqualTo("HIGH");
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(
                null, new BigDecimal("2500"), true, false)).isEqualTo("HIGH");
        assertThat(PortfolioRiskCalculator.resolveRiskLevel(
                null, new BigDecimal("10000"), false, false)).isNull();
    }

    private PortfolioRiskCalculator.StockPriceSeries series(
            String code, Long volume, NavigableMap<LocalDate, BigDecimal> closes) {
        return new PortfolioRiskCalculator.StockPriceSeries(code, volume, closes);
    }

    private NavigableMap<LocalDate, BigDecimal> constantCloses(int days, String close) {
        NavigableMap<LocalDate, BigDecimal> closes = new TreeMap<>();
        for (int i = 0; i < days; i++) {
            closes.put(BASE_DATE.plusDays(i), new BigDecimal(close));
        }
        return closes;
    }
}
