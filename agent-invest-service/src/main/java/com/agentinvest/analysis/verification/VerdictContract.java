package com.agentinvest.analysis.verification;

import lombok.experimental.UtilityClass;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

@UtilityClass
public class VerdictContract {

    public static final String STANCE_BULLISH = "BULLISH";
    public static final String STANCE_BEARISH = "BEARISH";
    public static final String STANCE_NEUTRAL = "NEUTRAL";
    public static final String STANCE_UNKNOWN = "UNKNOWN";
    public static final String ACTION_WATCH = "WATCH";

    public static final Set<String> VALID_STANCES = Set.of(
            STANCE_BULLISH,
            STANCE_BEARISH,
            STANCE_NEUTRAL
    );

    public static final Set<String> VALID_ACTIONS = Set.of(
            "BUY",
            "SELL",
            "HOLD",
            ACTION_WATCH,
            "REDUCE",
            "ADD"
    );

    public static final int DEFAULT_HORIZON_DAYS = 5;
    public static final int MIN_HORIZON_DAYS = 1;
    public static final int MAX_HORIZON_DAYS = 20;
    public static final int MAX_POINTS_COUNT = 10;
    public static final int MAX_POINT_LENGTH = 200;

    public static final BigDecimal DEFAULT_CONFIDENCE = new BigDecimal("50");
    public static final BigDecimal MIN_CONFIDENCE = BigDecimal.ZERO;
    public static final BigDecimal MAX_CONFIDENCE = new BigDecimal("100");

    public static boolean hasExplicitStance(String extractionStatus, String stance) {
        return VerdictExtractionResult.STATUS_SUCCESS.equals(extractionStatus) && isValidStance(stance);
    }

    public static boolean isValidStance(String value) {
        return value != null && VALID_STANCES.contains(value.toUpperCase(Locale.ROOT));
    }

    public static boolean isValidAction(String value) {
        return value != null && VALID_ACTIONS.contains(value.toUpperCase(Locale.ROOT));
    }
}
