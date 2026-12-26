package com.agentinvest.analysis.verification;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class JudgeDecisionExtractor {

    private static final Pattern JUDGE_JSON_PATTERN = Pattern.compile(
            "<\\s*judge_json\\s*>\\s*([\\s\\S]*?)\\s*<\\s*/\\s*judge_json\\s*>",
            Pattern.CASE_INSENSITIVE);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_TEXT_LENGTH = 240;
    private static final int MAX_LIST_SIZE = 8;

    public Map<String, Object> extract(String fullOutput) {
        String json = extractJudgeJson(fullOutput);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> raw = MAPPER.readValue(json, new TypeReference<>() {});
            Map<String, Object> result = new LinkedHashMap<>();
            putStringList(result, "adoptedDebaters", raw.get("adoptedDebaters"));
            putStringList(result, "rejectedDebaters", raw.get("rejectedDebaters"));
            putStringList(result, "coreDisagreements", raw.get("coreDisagreements"));
            putText(result, "rationale", raw.get("rationale"));
            Object finalWeights = raw.get("finalWeights");
            if (finalWeights instanceof Map<?, ?> weights) {
                Map<String, Object> normalizedWeights = new LinkedHashMap<>();
                weights.forEach((key, value) -> {
                    if (key != null && value != null) {
                        normalizedWeights.put(String.valueOf(key), value);
                    }
                });
                result.put("finalWeights", normalizedWeights);
            }
            return result.isEmpty() ? null : result;
        } catch (Exception ex) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("parseError", truncate(ex.getMessage()));
            return fallback;
        }
    }

    private String extractJudgeJson(String fullOutput) {
        if (fullOutput == null || fullOutput.isBlank()) {
            return null;
        }
        Matcher matcher = JUDGE_JSON_PATTERN.matcher(fullOutput);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private void putStringList(Map<String, Object> target, String key, Object value) {
        if (!(value instanceof List<?> list)) {
            return;
        }
        List<String> normalized = list.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .map(this::truncate)
                .limit(MAX_LIST_SIZE)
                .toList();
        if (!normalized.isEmpty()) {
            target.put(key, normalized);
        }
    }

    private void putText(Map<String, Object> target, String key, Object value) {
        if (value == null) {
            return;
        }
        String text = truncate(String.valueOf(value).trim());
        if (!text.isBlank()) {
            target.put(key, text);
        }
    }

    private String truncate(String value) {
        if (value == null || value.length() <= MAX_TEXT_LENGTH) {
            return value;
        }
        return value.substring(0, MAX_TEXT_LENGTH) + "...";
    }
}
