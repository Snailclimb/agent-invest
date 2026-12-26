package com.agentinvest.analysis.verification.vo;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Diagnostics for the current stock K-line query failure. Missing values remain unknown. */
public record AnalysisVerificationFailureDiagnosticsVO(
        String outcome,
        String source,
        String reason,
        Instant firstFailureAt,
        Instant latestFailureAt,
        Instant suggestedRetryAt) {

    public static final String FIRST_FAILURE_KEY = "klineQueryFailureSince";
    public static final String FIRST_FAILURE_INSTANT_KEY = "klineQueryFirstFailureAt";
    public static final String LATEST_FAILURE_KEY = "klineQueryFailure";
    private static final Pattern KLINE_ERROR = Pattern.compile(
            "kline query (timeout|error|interrupted|rate_limited|busy|unavailable|incompatible_basis)(?: after retry window)?");
    private static final Pattern SOURCE_NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} ._-]{0,63}");
    private static final Set<String> REASONS = Set.of(
            "local_rate_limit", "upstream_cooldown", "coordination_unavailable");

    public static Map<String, Object> latestFailureDetail(
            String outcome, String source, String reason, Instant observedAt, Instant retryAt) {
        Map<String, Object> fields = new HashMap<>();
        fields.put("outcome", outcome);
        fields.put("source", safeSource(source));
        fields.put("reason", safeReason(reason));
        fields.put("latestFailureAt", observedAt.toString());
        fields.put("suggestedRetryAt", retryAt != null ? retryAt.toString() : null);
        return fields;
    }

    public static AnalysisVerificationFailureDiagnosticsVO fromDetail(String errorMessage, Map<String, Object> detail) {
        if (errorMessage == null) return null;
        var match = KLINE_ERROR.matcher(errorMessage);
        if (!match.matches()) return null;
        String outcome = match.group(1);
        Map<String, Object> saved = detail != null ? detail : Map.of();
        Map<?, ?> latest = saved.get(LATEST_FAILURE_KEY) instanceof Map<?, ?> fields
                && outcome.equals(fields.get("outcome")) ? fields : Map.of();
        Instant firstFailureAt = parseInstant(saved.get(FIRST_FAILURE_INSTANT_KEY));
        return new AnalysisVerificationFailureDiagnosticsVO(
                outcome, safeSource(latest.get("source")), safeReason(latest.get("reason")),
                firstFailureAt != null ? firstFailureAt : parseLegacyLocalTime(saved.get(FIRST_FAILURE_KEY)),
                parseFailureTime(latest.get("latestFailureAt")),
                parseInstant(latest.get("suggestedRetryAt")));
    }

    private static String safeSource(Object value) {
        return value instanceof String source && SOURCE_NAME.matcher(source).matches()
                && !"none".equalsIgnoreCase(source) && !"unknown".equalsIgnoreCase(source) ? source : null;
    }

    private static String safeReason(Object value) {
        return value instanceof String reason && REASONS.contains(reason) ? reason : null;
    }

    private static Instant parseFailureTime(Object value) {
        Instant instant = parseInstant(value);
        return instant != null ? instant : parseLegacyLocalTime(value);
    }

    private static Instant parseLegacyLocalTime(Object value) {
        if (!(value instanceof String text)) return null;
        try {
            // 旧记录由 JVM 本地时间写入。按服务端当前默认时区读取，原值保留。
            return LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toInstant();
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static Instant parseInstant(Object value) {
        if (!(value instanceof String text)) return null;
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }
}
