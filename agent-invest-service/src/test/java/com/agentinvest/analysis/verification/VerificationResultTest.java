package com.agentinvest.analysis.verification;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class VerificationResultTest {

    private static final BigDecimal ENTRY = new BigDecimal("100.0000");

    @Test
    void unknownDirectionCannotBeScoredAsAMiss() {
        assertThrows(IllegalArgumentException.class, () -> VerificationResult.calculate(
                "UNKNOWN", ENTRY, null, null, ENTRY, ENTRY, ENTRY, 3));
    }

    @Test
    void bullish_directionHit_whenPositiveReturn() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("110"), bd("95"),
                bd("105"), bd("108"), bd("97"), 3);
        assertTrue(r.getDirectionHit());
        assertEquals(bd("5.0000"), r.getReturnPct());
    }

    @Test
    void bullish_directionMiss_whenNegativeReturn() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("110"), bd("95"),
                bd("96"), bd("102"), bd("90"), 3);
        assertFalse(r.getDirectionHit());
    }

    @Test
    void bearish_directionHit_whenNegativeReturn() {
        VerificationResult r = VerificationResult.calculate(
                "BEARISH", ENTRY, bd("90"), bd("105"),
                bd("94"), bd("98"), bd("92"), 3);
        assertTrue(r.getDirectionHit());
        assertEquals(bd("-6.0000"), r.getReturnPct());
    }

    @Test
    void neutral_directionHit_whenWithinThreshold() {
        VerificationResult r = VerificationResult.calculate(
                "NEUTRAL", ENTRY, null, null,
                bd("102"), bd("103"), bd("99"), 3);
        assertTrue(r.getDirectionHit());
        assertEquals(new BigDecimal("80.00"), r.getScore());
    }

    @Test
    void neutral_directionMiss_whenBeyondThreshold() {
        VerificationResult r = VerificationResult.calculate(
                "NEUTRAL", ENTRY, null, null,
                bd("104"), bd("105"), bd("99"), 3);
        assertFalse(r.getDirectionHit());
        assertEquals(new BigDecimal("60.00"), r.getScore());
    }

    @Test
    void targetHit_nullWhenNoTargetPrice() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, null, bd("95"),
                bd("105"), bd("108"), bd("97"), 3);
        assertNull(r.getTargetHit());
    }

    @Test
    void stopLossHit_nullWhenNoStopLossPrice() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("110"), null,
                bd("105"), bd("108"), bd("97"), 3);
        assertNull(r.getStopLossHit());
    }

    @Test
    void bullish_targetHit_whenMaxPriceExceedsTarget() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("108"), bd("95"),
                bd("105"), bd("109"), bd("97"), 3);
        assertTrue(r.getTargetHit());
    }

    @Test
    void bullish_targetMiss_whenMaxPriceBelowTarget() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("112"), bd("95"),
                bd("105"), bd("108"), bd("97"), 3);
        assertFalse(r.getTargetHit());
    }

    @Test
    void bearish_targetHit_whenMinPriceBelowTarget() {
        VerificationResult r = VerificationResult.calculate(
                "BEARISH", ENTRY, bd("95"), bd("108"),
                bd("94"), bd("99"), bd("92"), 3);
        assertTrue(r.getTargetHit());
    }

    @Test
    void bullish_stopLossHit_whenMinPriceAtOrBelowStopLoss() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("110"), bd("96"),
                bd("97"), bd("102"), bd("95"), 3);
        assertTrue(r.getStopLossHit());
    }

    @Test
    void score_clampedTo100() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("101"), bd("99"),
                bd("130"), bd("135"), bd("100"), 3);
        assertTrue(r.getDirectionHit());
        assertTrue(r.getTargetHit());
        assertFalse(r.getStopLossHit());
        assertEquals(new BigDecimal("100.00"), r.getScore());
    }

    @Test
    void score_usesPercentScaleRatherThanUnscaledCents() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, null, null,
                bd("105"), bd("108"), bd("97"), 3);

        assertEquals(new BigDecimal("65.00"), r.getScore());
    }

    @Test
    void score_preservesFractionalReturnReward() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, null, null,
                bd("105.50"), bd("108"), bd("97"), 3);

        assertEquals(new BigDecimal("65.50"), r.getScore());
    }

    @Test
    void score_notBelowZero() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, bd("110"), bd("99"),
                bd("80"), bd("98"), bd("79"), 3);
        assertTrue(r.getScore().compareTo(BigDecimal.ZERO) >= 0);
    }

    @Test
    void detail_containsStance() {
        VerificationResult r = VerificationResult.calculate(
                "BULLISH", ENTRY, null, null,
                bd("105"), bd("108"), bd("97"), 3);
        assertEquals("BULLISH", r.getDetail().get("stance"));
    }

    private static BigDecimal bd(String val) {
        return new BigDecimal(val);
    }
}
