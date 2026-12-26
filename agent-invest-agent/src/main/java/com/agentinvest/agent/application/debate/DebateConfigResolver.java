package com.agentinvest.agent.application.debate;

import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.agent.core.port.LlmProviderPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Resolves a raw strategy debate configuration to a validated, deterministic session snapshot.
 */
@Component
@RequiredArgsConstructor
public class DebateConfigResolver {

    private static final int MIN_DEBATERS = 2;
    private static final int MAX_DEBATERS = 3;

    private final LlmProviderPort llmProviderPort;

    public DebateConfig resolve(Map<String, Object> rawConfig) {
        DebateConfig parsed = DebateConfig.fromMap(rawConfig);
        List<String> availableProviderIds = llmProviderPort.availableProviderIds();
        List<Map<String, Object>> selectedModels =
                hasExplicitModels(rawConfig)
                        ? parseExplicitModels(rawConfig.get("debaterModels"))
                        : selectAutomaticModels(availableProviderIds);
        validateSelectedProviders(selectedModels, availableProviderIds);
        return new DebateConfig(
                parsed.mode(),
                parsed.rounds(),
                List.copyOf(selectedModels),
                parsed.maxInputTokensPerDebater());
    }

    private boolean hasExplicitModels(Map<String, Object> rawConfig) {
        return rawConfig != null && rawConfig.containsKey("debaterModels");
    }

    private List<Map<String, Object>> parseExplicitModels(Object rawModels) {
        if (!(rawModels instanceof List<?> models)) {
            throw new IllegalArgumentException("辩手模型配置必须是数组");
        }
        if (models.size() < MIN_DEBATERS || models.size() > MAX_DEBATERS) {
            throw new IllegalArgumentException("辩论模式必须配置 2 到 3 个辩手模型");
        }

        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> providerIds = new HashSet<>();
        for (Object item : models) {
            if (!(item instanceof Map<?, ?> model)) {
                throw new IllegalArgumentException("每个辩手模型必须包含 providerId");
            }
            Object rawProviderId = model.get("providerId");
            if (!(rawProviderId instanceof String providerId) || providerId.isBlank()) {
                throw new IllegalArgumentException("每个辩手模型必须包含非空 providerId");
            }
            String normalizedProviderId = providerId.trim();
            if (!providerIds.add(normalizedProviderId)) {
                throw new IllegalArgumentException("辩论模式必须配置 2 到 3 个不同的 Provider");
            }
            Map<String, Object> normalized = new LinkedHashMap<>();
            normalized.put("providerId", normalizedProviderId);
            Object rawLabel = model.get("label");
            normalized.put(
                    "label",
                    rawLabel instanceof String label && !label.isBlank()
                            ? label.trim()
                            : normalizedProviderId);
            result.add(normalized);
        }
        return result;
    }

    private List<Map<String, Object>> selectAutomaticModels(List<String> availableProviderIds) {
        if (availableProviderIds == null || availableProviderIds.size() < MIN_DEBATERS) {
            int available = availableProviderIds == null ? 0 : availableProviderIds.size();
            throw new IllegalArgumentException(
                    "辩论模式至少需要 2 个可用的 LLM Provider，当前仅有 " + available + " 个");
        }
        return availableProviderIds.stream()
                .limit(MAX_DEBATERS)
                .map(providerId -> {
                    Map<String, Object> model = new LinkedHashMap<>();
                    model.put("providerId", providerId);
                    model.put("label", providerId);
                    return model;
                })
                .toList();
    }

    private void validateSelectedProviders(
            List<Map<String, Object>> selectedModels,
            List<String> availableProviderIds) {
        Set<String> available = availableProviderIds == null
                ? Set.of()
                : Set.copyOf(availableProviderIds);
        List<String> unavailable = selectedModels.stream()
                .map(model -> (String) model.get("providerId"))
                .filter(providerId -> !available.contains(providerId))
                .toList();
        if (!unavailable.isEmpty()) {
            throw new IllegalArgumentException(
                    "辩手 Provider 已禁用、缺失或不可用: " + String.join(", ", unavailable));
        }
    }
}
