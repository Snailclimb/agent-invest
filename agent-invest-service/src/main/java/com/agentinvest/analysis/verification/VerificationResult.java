package com.agentinvest.analysis.verification;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VerificationResult {

    private BigDecimal closePrice;
    private BigDecimal maxPrice;
    private BigDecimal minPrice;
    private BigDecimal returnPct;
    private Boolean directionHit;
    private Boolean targetHit;
    private Boolean stopLossHit;
    private BigDecimal score;
    private Map<String, Object> detail;

    public static VerificationResult calculate(
            String stance,
            BigDecimal entryPrice,
            BigDecimal targetPrice,
            BigDecimal stopLossPrice,
            BigDecimal closePrice,
            BigDecimal maxPrice,
            BigDecimal minPrice,
            int neutralThresholdPct
    ) {
        if (entryPrice == null || entryPrice.compareTo(BigDecimal.ZERO) == 0) {
            throw new IllegalArgumentException("entryPrice must not be null or zero");
        }
        if (!VerdictContract.isValidStance(stance)) {
            throw new IllegalArgumentException("stance must be BULLISH, BEARISH or NEUTRAL");
        }

        BigDecimal returnPct = closePrice.subtract(entryPrice)
                .divide(entryPrice, 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100));

        String normalizedStance = stance.toUpperCase(Locale.ROOT);
        boolean directionHit = checkDirectionHit(normalizedStance, returnPct, neutralThresholdPct);
        Boolean targetHit = checkTargetHit(normalizedStance, targetPrice, maxPrice, minPrice);
        Boolean stopLossHit = checkStopLossHit(normalizedStance, stopLossPrice, maxPrice, minPrice);
        BigDecimal score = calculateScore(normalizedStance, returnPct, directionHit, targetHit, stopLossHit, neutralThresholdPct);

        Map<String, Object> detail = new HashMap<>();
        detail.put("stance", normalizedStance);
        detail.put("neutralThresholdPct", neutralThresholdPct);
        detail.put("returnPct", returnPct);

        return VerificationResult.builder()
                .closePrice(closePrice)
                .maxPrice(maxPrice)
                .minPrice(minPrice)
                .returnPct(returnPct)
                .directionHit(directionHit)
                .targetHit(targetHit)
                .stopLossHit(stopLossHit)
                .score(score)
                .detail(detail)
                .build();
    }

    static boolean checkDirectionHit(String stance, BigDecimal returnPct, int neutralThresholdPct) {
        return switch (stance) {
            case "BULLISH" -> returnPct.compareTo(BigDecimal.ZERO) > 0;
            case "BEARISH" -> returnPct.compareTo(BigDecimal.ZERO) < 0;
            case "NEUTRAL" -> returnPct.abs().compareTo(BigDecimal.valueOf(neutralThresholdPct)) <= 0;
            default -> false;
        };
    }

    static Boolean checkTargetHit(String stance, BigDecimal targetPrice, BigDecimal maxPrice, BigDecimal minPrice) {
        if (targetPrice == null) {
            return null;
        }
        return switch (stance) {
            case "BULLISH" -> maxPrice.compareTo(targetPrice) >= 0;
            case "BEARISH" -> minPrice.compareTo(targetPrice) <= 0;
            default -> null;
        };
    }

    static Boolean checkStopLossHit(String stance, BigDecimal stopLossPrice, BigDecimal maxPrice, BigDecimal minPrice) {
        if (stopLossPrice == null) {
            return null;
        }
        return switch (stance) {
            case "BULLISH" -> minPrice.compareTo(stopLossPrice) <= 0;
            case "BEARISH" -> maxPrice.compareTo(stopLossPrice) >= 0;
            default -> null;
        };
    }

    static BigDecimal calculateScore(String stance, BigDecimal returnPct, boolean directionHit,
                                      Boolean targetHit, Boolean stopLossHit, int neutralThresholdPct) {
        if ("NEUTRAL".equals(stance)) {
            return calculateNeutralScore(returnPct, neutralThresholdPct);
        }

        BigDecimal score = BigDecimal.ZERO;
        if (directionHit) {
            score = score.add(BigDecimal.valueOf(60));
        }

        if (targetHit != null && targetHit) {
            score = score.add(BigDecimal.valueOf(25));
        }
        if (stopLossHit != null) {
            if (!stopLossHit) {
                score = score.add(BigDecimal.valueOf(15));
            } else {
                score = score.subtract(BigDecimal.valueOf(20));
            }
        }

        if ("BULLISH".equals(stance) && returnPct.compareTo(BigDecimal.ZERO) > 0) {
            score = score.add(returnPct.min(BigDecimal.valueOf(20)));
        } else if ("BEARISH".equals(stance) && returnPct.compareTo(BigDecimal.ZERO) < 0) {
            score = score.add(returnPct.abs().min(BigDecimal.valueOf(20)));
        }

        return score.max(BigDecimal.ZERO).min(BigDecimal.valueOf(100))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal calculateNeutralScore(BigDecimal returnPct, int neutralThresholdPct) {
        BigDecimal absReturn = returnPct.abs();
        BigDecimal threshold = BigDecimal.valueOf(neutralThresholdPct);
        BigDecimal fivePct = new BigDecimal("5");

        if (absReturn.compareTo(threshold) <= 0) {
            return new BigDecimal("80.00");
        }
        if (absReturn.compareTo(fivePct) <= 0) {
            return new BigDecimal("60.00");
        }
        return new BigDecimal("30.00");
    }
}
