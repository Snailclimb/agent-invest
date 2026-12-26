package com.agentinvest.agent.core.model.debate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 辩论配置
 *
 * @param mode                  辩论模式：AUTO / ADVERSARIAL / MULTI_PERSPECTIVE
 * @param rounds                交叉质疑轮数（不含 Round 0 立论）
 * @param debaterModels         辩手模型配置列表（每项含 providerId 和 label）
 * @param maxInputTokensPerDebater 每位辩手输入 token 上限
 */
public record DebateConfig(
        String mode,
        int rounds,
        List<Map<String, Object>> debaterModels,
        int maxInputTokensPerDebater
) {
    private static final Set<String> VALID_MODES = Set.of("AUTO", "ADVERSARIAL", "MULTI_PERSPECTIVE");
    private static final int MIN_ROUNDS = 1;
    private static final int MAX_ROUNDS = 3;
    private static final int MIN_TOKENS = 1000;
    private static final int MAX_TOKENS = 12000;
    private static final int DEFAULT_TOKENS = 4000;
    private static final int MIN_DEBATER_MODELS = 2;

    public DebateConfig {
        if (debaterModels != null) {
            debaterModels = debaterModels.stream()
                    .map(model -> Collections.unmodifiableMap(new LinkedHashMap<>(model)))
                    .toList();
        }
    }

    public static DebateConfig fromMap(Map<String, Object> map) {
        if (map == null) {
            return new DebateConfig("ADVERSARIAL", 1, null, DEFAULT_TOKENS);
        }

        // mode: 仅允许合法值，非法默认 ADVERSARIAL
        String mode = map.get("mode") instanceof String s ? s : "ADVERSARIAL";
        if (!VALID_MODES.contains(mode)) {
            mode = "ADVERSARIAL";
        }

        // rounds: 限制 1~3
        int rounds = map.get("rounds") instanceof Number n ? n.intValue() : 1;
        rounds = Math.clamp(rounds, MIN_ROUNDS, MAX_ROUNDS);

        // debaterModels: 少于 2 个时返回 null，让 resolveDebaters 使用可用 provider 兜底
        List<Map<String, Object>> models = normalizeDebaterModels(map.get("debaterModels"));
        if (models != null && models.size() < MIN_DEBATER_MODELS) {
            models = null;
        }

        // maxInputTokensPerDebater: 默认 4000，限制 1000~12000
        int maxTokens = map.get("maxInputTokensPerDebater") instanceof Number n ? n.intValue() : DEFAULT_TOKENS;
        maxTokens = Math.clamp(maxTokens, MIN_TOKENS, MAX_TOKENS);

        return new DebateConfig(mode, rounds, models, maxTokens);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", mode);
        result.put("rounds", rounds);
        if (debaterModels != null) {
            result.put("debaterModels", debaterModels);
        }
        result.put("maxInputTokensPerDebater", maxInputTokensPerDebater);
        return result;
    }

    private static List<Map<String, Object>> normalizeDebaterModels(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return null;
        }
        List<Map<String, Object>> models = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                continue;
            }
            Object providerIdRaw = m.get("providerId");
            if (!(providerIdRaw instanceof String providerId) || providerId.isBlank()) {
                continue;
            }
            Map<String, Object> normalized = new LinkedHashMap<>();
            normalized.put("providerId", providerId);
            Object labelRaw = m.get("label");
            if (labelRaw instanceof String label && !label.isBlank()) {
                normalized.put("label", label);
            }
            models.add(normalized);
        }
        return models.isEmpty() ? null : models;
    }
}
