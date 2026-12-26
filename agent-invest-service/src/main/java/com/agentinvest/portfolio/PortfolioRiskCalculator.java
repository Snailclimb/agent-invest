package com.agentinvest.portfolio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeSet;

/**
 * 组合风险指标纯计算器：基于日 K 收盘价计算年化波动率、最大回撤和历史法 VaR 95%。
 *
 * <p>交易日期对齐：从所有股票都有历史价格的共同起点开始，取交易日并集（最多保留最近 60 个），
 * 单票在共同起点之后的某日无 K 线（停牌）时前向填充最近收盘价。</p>
 *
 * <p>全程 BigDecimal 计算，不使用 double。</p>
 */
public final class PortfolioRiskCalculator {

    /**
     * 计算风险指标所需的最少交易日数（对应 20 个日收益样本）
     */
    public static final int MIN_TRADING_DAYS = 21;

    /**
     * 风险窗口最多保留的交易日数
     */
    public static final int MAX_TRADING_DAYS = 60;

    private static final int TRADING_DAYS_PER_YEAR = 252;
    private static final int RATE_SCALE = 2;
    private static final MathContext MC = new MathContext(16, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private static final BigDecimal VOL_HIGH_THRESHOLD = new BigDecimal("35");
    private static final BigDecimal HHI_HIGH_THRESHOLD = new BigDecimal("2500");
    private static final BigDecimal VOL_LOW_THRESHOLD = new BigDecimal("20");
    private static final BigDecimal HHI_LOW_THRESHOLD = new BigDecimal("1500");

    private PortfolioRiskCalculator() {
    }

    /**
     * 单只持仓的日 K 收盘价序列。closeByDate 必须非空且按日期升序。
     */
    public record StockPriceSeries(
            String stockCode,
            Long volume,
            NavigableMap<LocalDate, BigDecimal> closeByDate) {
    }

    /**
     * 风险指标结果。tradingDays 为实际参与计算的交易日数；
     * 数据不足（&lt; {@link #MIN_TRADING_DAYS} 天）时三个指标均为 null。
     */
    public record RiskMetrics(
            BigDecimal annualizedVolatility,
            BigDecimal maxDrawdown,
            BigDecimal var95,
            int tradingDays) {
    }

    public static RiskMetrics calculate(List<StockPriceSeries> seriesList) {
        List<StockPriceSeries> holdings = seriesList == null ? List.of() : seriesList;
        TreeSet<LocalDate> dateUnion = new TreeSet<>();
        LocalDate commonStartDate = null;
        for (StockPriceSeries series : holdings) {
            dateUnion.addAll(series.closeByDate().keySet());
            LocalDate firstDate = series.closeByDate().firstKey();
            if (commonStartDate == null || firstDate.isAfter(commonStartDate)) {
                commonStartDate = firstDate;
            }
        }
        LocalDate calculationStartDate = commonStartDate;
        List<LocalDate> dates = dateUnion.stream()
                .filter(date -> calculationStartDate == null || !date.isBefore(calculationStartDate))
                .toList();
        if (dates.size() > MAX_TRADING_DAYS) {
            dates = new ArrayList<>(dates.subList(dates.size() - MAX_TRADING_DAYS, dates.size()));
        }
        if (dates.size() < MIN_TRADING_DAYS) {
            return new RiskMetrics(null, null, null, dates.size());
        }

        // 组合每日市值：共同历史起点之后，停牌日以前向最近收盘价填充。
        List<BigDecimal> values = new ArrayList<>(dates.size());
        for (LocalDate date : dates) {
            BigDecimal value = BigDecimal.ZERO;
            for (StockPriceSeries series : holdings) {
                Map.Entry<LocalDate, BigDecimal> entry = series.closeByDate().floorEntry(date);
                BigDecimal close = entry.getValue();
                value = value.add(close.multiply(BigDecimal.valueOf(series.volume())));
            }
            values.add(value);
        }

        List<BigDecimal> returns = new ArrayList<>(values.size() - 1);
        for (int i = 1; i < values.size(); i++) {
            BigDecimal previous = values.get(i - 1);
            if (previous.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            returns.add(values.get(i).divide(previous, MC).subtract(BigDecimal.ONE));
        }

        return new RiskMetrics(
                annualizedVolatility(returns),
                maxDrawdown(values),
                historicalVar95(returns),
                dates.size());
    }

    /**
     * 风险等级：年化波动率 ≥35% 或 HHI ≥2500 为 HIGH；
     * 波动率 &lt;20% 且 HHI &lt;1500 为 LOW；其余 MEDIUM。
     * 波动率缺失时仍可由 HHI 判定 HIGH，否则为 null。
     */
    public static String resolveRiskLevel(BigDecimal annualizedVolatility, BigDecimal hhi) {
        return resolveRiskLevel(annualizedVolatility, hhi, true, true);
    }

    /**
     * 带数据可信条件的风险分级。高波动在部分历史覆盖下仍保守提示 HIGH；
     * HHI 仅在实时行情覆盖完整时参与高风险判定，LOW/MEDIUM 则要求两类数据都完整。
     */
    public static String resolveRiskLevel(
            BigDecimal annualizedVolatility,
            BigDecimal hhi,
            boolean concentrationComplete,
            boolean riskDataComplete) {
        if (!highRiskReasons(annualizedVolatility, hhi, concentrationComplete).isEmpty()) {
            return "HIGH";
        }
        if (annualizedVolatility == null || !riskDataComplete || !concentrationComplete) {
            return null;
        }
        if (annualizedVolatility.compareTo(VOL_LOW_THRESHOLD) < 0
                && (hhi == null || hhi.compareTo(HHI_LOW_THRESHOLD) < 0)) {
            return "LOW";
        }
        return "MEDIUM";
    }

    public static List<String> highRiskReasons(
            BigDecimal annualizedVolatility, BigDecimal hhi, boolean concentrationComplete) {
        List<String> reasons = new ArrayList<>();
        if (concentrationComplete && hhi != null && hhi.compareTo(HHI_HIGH_THRESHOLD) >= 0) {
            reasons.add("HIGH_CONCENTRATION");
        }
        if (annualizedVolatility != null && annualizedVolatility.compareTo(VOL_HIGH_THRESHOLD) >= 0) {
            reasons.add("HIGH_VOLATILITY");
        }
        return List.copyOf(reasons);
    }

    /**
     * 年化波动率 = 日收益样本标准差 × √252（百分比数值）。
     */
    private static BigDecimal annualizedVolatility(List<BigDecimal> returns) {
        int n = returns.size();
        if (n < 2) {
            return null;
        }
        BigDecimal mean = returns.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(n), MC);
        BigDecimal squaredDiffSum = returns.stream()
                .map(r -> r.subtract(mean).pow(2))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal variance = squaredDiffSum.divide(BigDecimal.valueOf(n - 1L), MC);
        BigDecimal annualizationFactor = new BigDecimal(TRADING_DAYS_PER_YEAR).sqrt(MC);
        return scaleRate(variance.sqrt(MC).multiply(annualizationFactor).multiply(HUNDRED));
    }

    /**
     * 最大回撤 = max((历史峰值 - 当日市值) / 历史峰值)，正数百分比幅度。
     */
    private static BigDecimal maxDrawdown(List<BigDecimal> values) {
        BigDecimal peak = null;
        BigDecimal maxDrawdown = BigDecimal.ZERO;
        for (BigDecimal value : values) {
            if (peak == null || value.compareTo(peak) > 0) {
                peak = value;
            }
            if (peak.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal drawdown = peak.subtract(value).divide(peak, MC);
            if (drawdown.compareTo(maxDrawdown) > 0) {
                maxDrawdown = drawdown;
            }
        }
        return scaleRate(maxDrawdown.multiply(HUNDRED));
    }

    /**
     * 历史法 VaR 95% = 日收益升序第 5% 分位的损失幅度（正数百分比）。
     * 分位取 rank = ceil(0.05 × n) 个最小收益；分位为正时 VaR 为 0。
     */
    private static BigDecimal historicalVar95(List<BigDecimal> returns) {
        int n = returns.size();
        if (n == 0) {
            return null;
        }
        List<BigDecimal> sorted = returns.stream().sorted().toList();
        int rank = (n * 5 + 99) / 100;
        BigDecimal quantile = sorted.get(Math.max(0, rank - 1));
        BigDecimal loss = quantile.negate().max(BigDecimal.ZERO);
        return scaleRate(loss.multiply(HUNDRED));
    }

    private static BigDecimal scaleRate(BigDecimal value) {
        return value.setScale(RATE_SCALE, RoundingMode.HALF_UP);
    }
}
