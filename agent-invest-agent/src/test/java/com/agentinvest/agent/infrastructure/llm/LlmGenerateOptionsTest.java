package com.agentinvest.agent.infrastructure.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentinvest.agent.infrastructure.persistence.mapper.LlmProviderConfigQueryMapper.ProviderConfigRow;
import io.agentscope.core.model.GenerateOptions;
import org.junit.jupiter.api.Test;

class LlmGenerateOptionsTest {

    @Test
    void databaseRowAndGenerateOptionsCarryOutputTokenLimit() {
        ProviderConfigRow row = new ProviderConfigRow(
                "deepseek",
                "deepseek-chat",
                "encrypted",
                "https://api.deepseek.com",
                0.3D,
                3072);

        GenerateOptions options = LLMProviderManager.buildGenerateOptions(
                row.modelName(),
                row.temperature(),
                row.maxTokens());

        assertThat(options.getModelName()).isEqualTo("deepseek-chat");
        assertThat(options.getTemperature()).isEqualTo(0.3D);
        assertThat(options.getMaxTokens()).isEqualTo(3072);
    }
}
