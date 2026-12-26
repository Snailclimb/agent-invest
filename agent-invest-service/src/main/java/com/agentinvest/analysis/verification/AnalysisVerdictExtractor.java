package com.agentinvest.analysis.verification;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Component
public class AnalysisVerdictExtractor {

    private static final Logger log = LoggerFactory.getLogger(AnalysisVerdictExtractor.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public VerdictExtractionResult extract(String fullOutput, String fallbackStance, String fallbackCoreThesis) {
        if (fullOutput == null || fullOutput.isBlank()) {
            return buildFailed("fullOutput is empty", fallbackStance, fallbackCoreThesis);
        }

        String jsonStr = extractVerdictJson(fullOutput);
        if (jsonStr == null) {
            return buildPartial(fallbackStance, fallbackCoreThesis, "verdict_json tag not found");
        }

        Map<String, Object> fields;
        try {
            fields = MAPPER.readValue(jsonStr, new TypeReference<>() {});
        } catch (Exception e) {
            return buildPartial(fallbackStance, fallbackCoreThesis, "JSON parse error: " + e.getMessage());
        }

        if (fields == null) return buildFailed("verdict_json is null", fallbackStance, fallbackCoreThesis);
        return buildFromFields(fields, fallbackStance, fallbackCoreThesis);
    }

    String extractVerdictJson(String fullOutput) {
        int start = fullOutput.indexOf("<verdict_json>");
        if (start < 0) {
            return null;
        }
        start += "<verdict_json>".length();
        int end = fullOutput.indexOf("</verdict_json>", start);
        if (end < 0) {
            return null;
        }
        return fullOutput.substring(start, end).trim();
    }

    private VerdictExtractionResult buildFromFields(Map<String, Object> fields, String fallbackStance, String fallbackCoreThesis) {
        String stance = resolveStance(fields, fallbackStance);
        if (stance == null) {
            return buildFailed("invalid stance and no fallback", null, fallbackCoreThesis);
        }

        String action = resolveAction(fields);
        BigDecimal confidence = resolveConfidence(fields);
        Integer horizonDays = resolveHorizonDays(fields);
        BigDecimal entryPrice = toBigDecimal(fields.get("entryPrice"));
        BigDecimal targetPrice = toBigDecimal(fields.get("targetPrice"));
        BigDecimal stopLossPrice = toBigDecimal(fields.get("stopLossPrice"));
        List<String> riskPoints = truncatePoints(toStringList(fields.get("riskPoints")));
        List<String> watchPoints = truncatePoints(toStringList(fields.get("watchPoints")));

        return VerdictExtractionResult.builder()
                .quoteFacts(fields.get("quoteFacts") instanceof List<?> facts ? facts
                        : fields.containsKey("quoteFacts") ? List.of(Map.of("invalid", true)) : List.of())
                .status(VerdictExtractionResult.STATUS_SUCCESS)
                .stance(stance)
                .action(action)
                .confidence(confidence)
                .horizonDays(horizonDays)
                .entryPrice(entryPrice)
                .targetPrice(targetPrice)
                .stopLossPrice(stopLossPrice)
                .coreThesis(fallbackCoreThesis)
                .riskPoints(riskPoints)
                .watchPoints(watchPoints)
                .build();
    }

    private String resolveStance(Map<String, Object> fields, String fallbackStance) {
        Object val = fields.get("stance");
        if (val instanceof String s) {
            String normalized = normalizeStance(s);
            if (normalized != null) {
                return normalized;
            }
        }
        String normalizedFallback = normalizeStance(fallbackStance);
        if (normalizedFallback != null) {
            return normalizedFallback;
        }
        return null;
    }

    private String normalizeStance(String stance) {
        if (stance == null || stance.isBlank()) {
            return null;
        }
        String normalized = stance.trim()
                .toUpperCase()
                .replace('-', '_')
                .replace(' ', '_');
        if (VerdictContract.isValidStance(normalized)) {
            return normalized;
        }
        return switch (normalized) {
            case "NEUTRAL_BULLISH", "BULLISH_NEUTRAL", "SLIGHTLY_BULLISH", "WEAK_BULLISH" ->
                    VerdictContract.STANCE_BULLISH;
            case "NEUTRAL_BEARISH", "BEARISH_NEUTRAL", "SLIGHTLY_BEARISH", "WEAK_BEARISH" ->
                    VerdictContract.STANCE_BEARISH;
            default -> null;
        };
    }

    private String resolveAction(Map<String, Object> fields) {
        Object val = fields.get("action");
        if (val instanceof String s && VerdictContract.isValidAction(s)) {
            return s.toUpperCase();
        }
        return null;
    }

    private BigDecimal resolveConfidence(Map<String, Object> fields) {
        BigDecimal val = toBigDecimal(fields.get("confidence"));
        if (val == null) {
            return VerdictContract.DEFAULT_CONFIDENCE;
        }
        if (val.compareTo(BigDecimal.ZERO) > 0 && val.compareTo(BigDecimal.ONE) <= 0) {
            val = val.multiply(VerdictContract.MAX_CONFIDENCE);
        }
        return val.max(VerdictContract.MIN_CONFIDENCE).min(VerdictContract.MAX_CONFIDENCE);
    }

    private Integer resolveHorizonDays(Map<String, Object> fields) {
        Object val = fields.get("horizonDays");
        int days = VerdictContract.DEFAULT_HORIZON_DAYS;
        if (val instanceof Number n) {
            days = n.intValue();
        } else if (val instanceof String s && !s.isBlank()) {
            try {
                days = Integer.parseInt(s.trim());
            } catch (NumberFormatException _) {
            }
        }
        return Math.clamp(days, VerdictContract.MIN_HORIZON_DAYS, VerdictContract.MAX_HORIZON_DAYS);
    }

    private VerdictExtractionResult buildPartial(String fallbackStance, String fallbackCoreThesis, String error) {
        String stance = normalizeStance(fallbackStance);
        if (stance == null) {
            return buildFailed(error, fallbackStance, fallbackCoreThesis);
        }
        return VerdictExtractionResult.builder()
                .status(VerdictExtractionResult.STATUS_PARTIAL)
                .errorMessage(error)
                .stance(stance)
                .action(VerdictContract.DEFAULT_ACTION)
                .confidence(VerdictContract.DEFAULT_CONFIDENCE)
                .horizonDays(VerdictContract.DEFAULT_HORIZON_DAYS)
                .coreThesis(fallbackCoreThesis)
                .riskPoints(Collections.emptyList())
                .watchPoints(Collections.emptyList())
                .build();
    }

    private VerdictExtractionResult buildFailed(String error, String fallbackStance, String fallbackCoreThesis) {
        return VerdictExtractionResult.builder()
                .status(VerdictExtractionResult.STATUS_FAILED)
                .errorMessage(error)
                .stance(VerdictContract.STANCE_UNKNOWN)
                .action(null)
                .confidence(null)
                .horizonDays(VerdictContract.DEFAULT_HORIZON_DAYS)
                .coreThesis(fallbackCoreThesis)
                .riskPoints(Collections.emptyList())
                .watchPoints(Collections.emptyList())
                .build();
    }

    private BigDecimal toBigDecimal(Object val) {
        if (val instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        if (val instanceof String s && !s.isBlank()) {
            try {
                return new BigDecimal(s);
            } catch (NumberFormatException _) {
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private List<String> toStringList(Object val) {
        if (val instanceof List<?> list) {
            return list.stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .toList();
        }
        return Collections.emptyList();
    }

    private List<String> truncatePoints(List<String> points) {
        if (points == null || points.isEmpty()) {
            return Collections.emptyList();
        }
        return points.stream()
                .map(p -> p.length() > VerdictContract.MAX_POINT_LENGTH
                        ? p.substring(0, VerdictContract.MAX_POINT_LENGTH) : p)
                .limit(VerdictContract.MAX_POINTS_COUNT)
                .toList();
    }
}
