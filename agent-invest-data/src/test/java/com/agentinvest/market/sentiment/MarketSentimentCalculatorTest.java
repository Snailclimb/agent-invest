package com.agentinvest.market.sentiment;

import com.stock.crawler.model.MarketBreadthSnapshot;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class MarketSentimentCalculatorTest {

    private static final Instant AS_OF = Instant.parse("2026-07-10T02:40:00Z");

    @Test
    void calculatesAReadyScoreFromMarketBreadth() {
        MarketSentimentCalculator calculator = new MarketSentimentCalculator(
                new MarketSentimentProperties(), ZoneId.of("Asia/Shanghai"));

        MarketSentimentSnapshot snapshot = calculator.calculate(distributionBreadth(), AS_OF);

        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.READY);
        assertThat(snapshot.score()).isEqualTo(70);
        assertThat(snapshot.label()).isEqualTo("偏暖");
        assertThat(snapshot.confidence()).isGreaterThan(0.8D);
        assertThat(snapshot.components().averageChange()).isNull();
        assertThat(snapshot.components().trend()).isNull();
    }

    @Test
    void keepsLegacyAverageChangeInTheEffectiveWeightCalculation() {
        MarketSentimentCalculator calculator = new MarketSentimentCalculator(
                new MarketSentimentProperties(), ZoneId.of("Asia/Shanghai"));

        MarketSentimentSnapshot snapshot = calculator.calculate(legacyBreadth(), AS_OF);

        assertThat(snapshot.score()).isEqualTo(70);
        assertThat(snapshot.components().averageChange()).isNotNull();
        assertThat(snapshot.components().averageChange()).isCloseTo(0.291D, within(0.001D));
    }

    @Test
    void marksTheOpeningWindowAsWarmingUp() {
        MarketSentimentCalculator calculator = new MarketSentimentCalculator(
                new MarketSentimentProperties(), ZoneId.of("Asia/Shanghai"));
        Instant openingTime = Instant.parse("2026-07-10T01:35:00Z");

        MarketSentimentSnapshot snapshot = calculator.calculate(distributionBreadth(), openingTime);

        assertThat(snapshot.status()).isEqualTo(MarketSentimentStatus.WARMING_UP);
        assertThat(snapshot.score()).isEqualTo(70);
    }

    private MarketBreadthSnapshot distributionBreadth() {
        return new MarketBreadthSnapshot(
                2,
                AS_OF,
                1200,
                600,
                1200,
                50,
                100,
                20,
                100,
                20,
                null);
    }

    private MarketBreadthSnapshot legacyBreadth() {
        return new MarketBreadthSnapshot(
                1,
                AS_OF,
                1200,
                600,
                1200,
                50,
                100,
                20,
                100,
                20,
                new BigDecimal("0.60"));
    }
}
