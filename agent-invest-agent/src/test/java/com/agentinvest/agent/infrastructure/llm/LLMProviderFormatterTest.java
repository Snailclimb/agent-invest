package com.agentinvest.agent.infrastructure.llm;

import io.agentscope.extensions.model.openai.compat.deepseek.DeepSeekFormatter;
import io.agentscope.extensions.model.openai.compat.glm.GLMFormatter;
import io.agentscope.extensions.model.openai.compat.kimi.KimiFormatter;
import io.agentscope.extensions.model.openai.compat.minimax.MiniMaxFormatter;
import io.agentscope.extensions.model.openai.formatter.OpenAIChatFormatter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LLMProviderFormatterTest {

    @Test
    void providerFormatterUsesAgentScopeCompatibilityImplementations() {
        assertThat(LLMProviderManager.resolveProviderFormatter("deepseek"))
                .isInstanceOf(DeepSeekFormatter.class);
        assertThat(LLMProviderManager.resolveProviderFormatter(" GLM "))
                .isInstanceOf(GLMFormatter.class);
        assertThat(LLMProviderManager.resolveProviderFormatter("moonshot"))
                .isInstanceOf(KimiFormatter.class);
        assertThat(LLMProviderManager.resolveProviderFormatter("KIMI"))
                .isInstanceOf(KimiFormatter.class);
        assertThat(LLMProviderManager.resolveProviderFormatter("minimax"))
                .isInstanceOf(MiniMaxFormatter.class);
        assertThat(LLMProviderManager.resolveProviderFormatter("openai"))
                .isExactlyInstanceOf(OpenAIChatFormatter.class);
        assertThat(LLMProviderManager.resolveProviderFormatter("custom-compatible"))
                .isExactlyInstanceOf(OpenAIChatFormatter.class);
        assertThat(LLMProviderManager.resolveProviderFormatter(null))
                .isExactlyInstanceOf(OpenAIChatFormatter.class);
    }
}
