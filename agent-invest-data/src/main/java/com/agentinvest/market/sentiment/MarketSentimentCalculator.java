package com.agentinvest.market.sentiment;

import com.stock.crawler.model.MarketBreadthSnapshot;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * 基于市场广度的确定性市场情绪评分器。
 */
public class MarketSentimentCalculator {

    private static final double BREADTH_WEIGHT = 0.40D;
    private static final double LIMIT_WEIGHT = 0.20D;
    private static final double AVERAGE_CHANGE_WEIGHT = 0.10D;
    private static final double EXTREME_WEIGHT = 0.20D;

    private final MarketSentimentProperties properties;
    private final ZoneId marketZone;

    public MarketSentimentCalculator(MarketSentimentProperties properties, ZoneId marketZone) {
        this.properties = properties;
        this.marketZone = marketZone;
    }

    public MarketSentimentSnapshot calculate(MarketBreadthSnapshot breadth, Instant calculatedAt) {
        return calculate(breadth, calculatedAt, MarketLimitCounts.estimate(breadth, calculatedAt));
    }

    MarketSentimentSnapshot calculate(MarketBreadthSnapshot breadth, Instant calculatedAt, MarketLimitCounts limits) {
        int activeCount = breadth.getActiveCount();
        int totalCount = activeCount + breadth.getSuspendedCount();
        double breadthComponent = ratio(breadth.getRiseCount() - breadth.getFallCount(), activeCount);
        double limitComponent = ratio(
                limits.up() - limits.down(),
                limits.up() + limits.down() + properties.getLimitSmoothing());
        double extremeComponent = ratio(
                breadth.getStrongUpCount() - breadth.getStrongDownCount(),
                breadth.getStrongUpCount() + breadth.getStrongDownCount() + properties.getExtremeSmoothing());
        Double averageChangeComponent = null;
        double weightedScore = BREADTH_WEIGHT * breadthComponent
                + LIMIT_WEIGHT * limitComponent
                + EXTREME_WEIGHT * extremeComponent;
        double effectiveWeight = BREADTH_WEIGHT + LIMIT_WEIGHT + EXTREME_WEIGHT;
        if (breadth.getAverageChangePercent() != null) {
            averageChangeComponent = Math.tanh(
                    breadth.getAverageChangePercent().doubleValue()
                            / properties.getAverageChangeScale());
            weightedScore += AVERAGE_CHANGE_WEIGHT * averageChangeComponent;
            effectiveWeight += AVERAGE_CHANGE_WEIGHT;
        }
        double normalizedScore = clamp(weightedScore / effectiveWeight);
        int score = (int) Math.round(50D + 50D * normalizedScore);
        double activeRatio = ratio(activeCount, totalCount);
        double confidence = clamp(
                0.70D * activeRatio
                        + 0.30D * Math.min(1D, activeCount / (double) properties.getConfidenceFullSampleSize()));
        MarketSentimentStatus status = isWarmingUp(calculatedAt, activeRatio)
                ? MarketSentimentStatus.WARMING_UP
                : MarketSentimentStatus.READY;
        Instant asOf = breadth.getAsOf() == null ? calculatedAt : breadth.getAsOf();
        return new MarketSentimentSnapshot(
                status,
                score,
                labelOf(score),
                confidence,
                asOf,
                null,
                null,
                new MarketSentimentComponents(
                        breadthComponent,
                        limitComponent,
                        averageChangeComponent,
                        extremeComponent,
                        null), limits);
    }

    private boolean isWarmingUp(Instant calculatedAt, double activeRatio) {
        LocalTime marketTime = calculatedAt.atZone(marketZone).toLocalTime();
        return marketTime.toSecondOfDay() < properties.getWarmingUpUntilMinuteOfDay() * 60
                || activeRatio < properties.getMinimumActiveRatio();
    }

    private String labelOf(int score) {
        if (score <= 20) {
            return "极冷";
        }
        if (score <= 40) {
            return "偏冷";
        }
        if (score < 60) {
            return "中性";
        }
        if (score < 80) {
            return "偏暖";
        }
        return "高热";
    }

    private double ratio(double numerator, double denominator) {
        return denominator <= 0D ? 0D : numerator / denominator;
    }

    private double clamp(double value) {
        return Math.max(-1D, Math.min(1D, value));
    }
}
