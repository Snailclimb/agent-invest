package com.agentinvest.analysis.verification;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class AnalysisVerdictExtractor {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** 只接受投资经理在结构化观点中明确给出的方向，不能用正文关键词或操作建议补全。 */
    public VerdictExtractionResult extract(String fullOutput, String coreThesis) {
        if (fullOutput == null || fullOutput.isBlank()) {
            return buildFailed("投资经理未输出报告", coreThesis);
        }

        String jsonStr = extractVerdictJson(fullOutput);
        if (jsonStr == null) {
            return buildFailed("报告中缺少完整的 verdict_json 标签或存在多份观点", coreThesis);
        }

        Map<String, Object> fields;
        try {
            fields = MAPPER.readValue(jsonStr, new TypeReference<>() {});
        } catch (JsonProcessingException e) {
            return buildFailed("verdict_json 格式错误或含重复字段", coreThesis);
        }

        if (fields == null) return buildFailed("verdict_json 为空", coreThesis);
        return buildFromFields(fields, coreThesis);
    }

    String extractVerdictJson(String fullOutput) {
        int start = fullOutput.indexOf("<verdict_json>");
        if (start < 0) {
            return null;
        }
        start += "<verdict_json>".length();
        int end = fullOutput.indexOf("</verdict_json>", start);
        if (end < 0 || fullOutput.indexOf("<verdict_json>", start) >= 0) {
            return null;
        }
        return fullOutput.substring(start, end).trim();
    }

    private VerdictExtractionResult buildFromFields(Map<String, Object> fields, String coreThesis) {
        String stance = fields.get("stance") instanceof String value ? normalizeStance(value) : null;
        BigDecimal entryPrice = toBigDecimal(fields.get("entryPrice"));
        List<?> quoteFacts = fields.get("quoteFacts") instanceof List<?> facts ? facts
                : fields.containsKey("quoteFacts") ? List.of(Map.of("invalid", true)) : List.of();
        if (stance == null) {
            // 方向缺失时仍核对已声明的报价，避免把价格冲突误报成信息不全。
            var failed = buildFailed("verdict_json 中缺少有效的 stance 方向", coreThesis);
            failed.setEntryPrice(entryPrice);
            failed.setQuoteFacts(quoteFacts);
            return failed;
        }

        String action = resolveAction(fields);
        BigDecimal confidence = resolveConfidence(fields);
        Integer horizonDays = resolveHorizonDays(fields);
        BigDecimal targetPrice = toBigDecimal(fields.get("targetPrice"));
        BigDecimal stopLossPrice = toBigDecimal(fields.get("stopLossPrice"));
        List<String> riskPoints = truncatePoints(toStringList(fields.get("riskPoints")));
        List<String> watchPoints = truncatePoints(toStringList(fields.get("watchPoints")));

        return VerdictExtractionResult.builder()
                .quoteFacts(quoteFacts)
                .status(VerdictExtractionResult.STATUS_SUCCESS)
                .stance(stance)
                .action(action)
                .confidence(confidence)
                .horizonDays(horizonDays)
                .entryPrice(entryPrice)
                .targetPrice(targetPrice)
                .stopLossPrice(stopLossPrice)
                .coreThesis(coreThesis)
                .riskPoints(riskPoints)
                .watchPoints(watchPoints)
                .build();
    }

    private String normalizeStance(String stance) {
        if (stance.isBlank()) {
            return null;
        }
        String normalized = stance.trim()
                .toUpperCase(Locale.ROOT)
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
            return s.toUpperCase(Locale.ROOT);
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

    private VerdictExtractionResult buildFailed(String error, String coreThesis) {
        return VerdictExtractionResult.builder()
                .status(VerdictExtractionResult.STATUS_FAILED)
                .errorMessage(error)
                .stance(VerdictContract.STANCE_UNKNOWN)
                .action(null)
                .confidence(null)
                .horizonDays(VerdictContract.DEFAULT_HORIZON_DAYS)
                .coreThesis(coreThesis)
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
