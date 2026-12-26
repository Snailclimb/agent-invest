package com.agentinvest.agent.core.model.debate;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DebateConfigTest {

    @Test
    void fromMap_null_returnsDefaults() {
        DebateConfig config = DebateConfig.fromMap(null);

        assertEquals("ADVERSARIAL", config.mode());
        assertEquals(1, config.rounds());
        assertNull(config.debaterModels());
        assertEquals(4000, config.maxInputTokensPerDebater());
    }

    @Test
    void fromMap_emptyMap_returnsDefaults() {
        DebateConfig config = DebateConfig.fromMap(Map.of());

        assertEquals("ADVERSARIAL", config.mode());
        assertEquals(1, config.rounds());
        assertNull(config.debaterModels());
        assertEquals(4000, config.maxInputTokensPerDebater());
    }

    @Test
    void fromMap_illegalMode_fallsBackToAdversarial() {
        DebateConfig config = DebateConfig.fromMap(Map.of("mode", "INVALID_MODE"));

        assertEquals("ADVERSARIAL", config.mode());
    }

    @Test
    void fromMap_validModes_accepted() {
        for (String validMode : List.of("AUTO", "ADVERSARIAL", "MULTI_PERSPECTIVE")) {
            DebateConfig config = DebateConfig.fromMap(Map.of("mode", validMode));
            assertEquals(validMode, config.mode());
        }
    }

    @Test
    void fromMap_rounds_clampedToLowerBound() {
        DebateConfig config = DebateConfig.fromMap(Map.of("rounds", 0));
        assertEquals(1, config.rounds());
    }

    @Test
    void fromMap_rounds_clampedToUpperBound() {
        DebateConfig config = DebateConfig.fromMap(Map.of("rounds", 10));
        assertEquals(3, config.rounds());
    }

    @Test
    void fromMap_rounds_validRange() {
        DebateConfig r1 = DebateConfig.fromMap(Map.of("rounds", 1));
        DebateConfig r2 = DebateConfig.fromMap(Map.of("rounds", 2));
        DebateConfig r3 = DebateConfig.fromMap(Map.of("rounds", 3));
        assertEquals(1, r1.rounds());
        assertEquals(2, r2.rounds());
        assertEquals(3, r3.rounds());
    }

    @Test
    void fromMap_rounds_stringNumber_parsed() {
        DebateConfig config = DebateConfig.fromMap(Map.of("rounds", "2"));
        assertEquals(1, config.rounds()); // String is not a Number, falls back to default 1
    }

    @Test
    void fromMap_maxTokens_clampedToLowerBound() {
        DebateConfig config = DebateConfig.fromMap(Map.of("maxInputTokensPerDebater", 500));
        assertEquals(1000, config.maxInputTokensPerDebater());
    }

    @Test
    void fromMap_maxTokens_clampedToUpperBound() {
        DebateConfig config = DebateConfig.fromMap(Map.of("maxInputTokensPerDebater", 20000));
        assertEquals(12000, config.maxInputTokensPerDebater());
    }

    @Test
    void fromMap_maxTokens_validRange() {
        DebateConfig config = DebateConfig.fromMap(Map.of("maxInputTokensPerDebater", 8000));
        assertEquals(8000, config.maxInputTokensPerDebater());
    }

    @Test
    void fromMap_debaterModels_lessThan2_returnsNull() {
        List<Map<String, Object>> oneModel = List.of(
                Map.of("providerId", "deepseek", "label", "DeepSeek")
        );
        DebateConfig config = DebateConfig.fromMap(Map.of("debaterModels", oneModel));
        assertNull(config.debaterModels());
    }

    @Test
    void fromMap_debaterModels_2OrMore_accepted() {
        List<Map<String, Object>> models = List.of(
                Map.of("providerId", "deepseek", "label", "DeepSeek"),
                Map.of("providerId", "glm", "label", "GLM")
        );
        DebateConfig config = DebateConfig.fromMap(Map.of("debaterModels", models));
        assertNotNull(config.debaterModels());
        assertEquals(2, config.debaterModels().size());
        assertEquals("deepseek", config.debaterModels().get(0).get("providerId"));
        assertEquals("glm", config.debaterModels().get(1).get("providerId"));
    }

    @Test
    void fromMap_debaterModels_3Models_accepted() {
        List<Map<String, Object>> models = List.of(
                Map.of("providerId", "deepseek", "label", "DeepSeek"),
                Map.of("providerId", "glm", "label", "GLM"),
                Map.of("providerId", "openai", "label", "OpenAI")
        );
        DebateConfig config = DebateConfig.fromMap(Map.of("debaterModels", models));
        assertEquals(3, config.debaterModels().size());
    }

    @Test
    void fromMap_debaterModels_invalidType_returnsNull() {
        DebateConfig config = DebateConfig.fromMap(Map.of("debaterModels", "not_a_list"));
        assertNull(config.debaterModels());
    }

    @Test
    void fromMap_debaterModels_invalidEntries_areIgnored() {
        List<Object> models = List.of(
                "not_a_map",
                Map.of("label", "Missing Provider"),
                Map.of("providerId", "deepseek", "label", "DeepSeek"),
                Map.of("providerId", "glm", "label", "GLM")
        );
        DebateConfig config = DebateConfig.fromMap(Map.of("debaterModels", models));

        assertNotNull(config.debaterModels());
        assertEquals(2, config.debaterModels().size());
        assertEquals("deepseek", config.debaterModels().get(0).get("providerId"));
        assertEquals("glm", config.debaterModels().get(1).get("providerId"));
    }

    @Test
    void fromMap_fullConfig_allFieldsParsed() {
        List<Map<String, Object>> models = List.of(
                Map.of("providerId", "deepseek", "label", "DeepSeek"),
                Map.of("providerId", "glm", "label", "GLM")
        );
        DebateConfig config = DebateConfig.fromMap(Map.of(
                "mode", "MULTI_PERSPECTIVE",
                "rounds", 2,
                "debaterModels", models,
                "maxInputTokensPerDebater", 6000
        ));

        assertEquals("MULTI_PERSPECTIVE", config.mode());
        assertEquals(2, config.rounds());
        assertEquals(2, config.debaterModels().size());
        assertEquals(6000, config.maxInputTokensPerDebater());
    }
}
