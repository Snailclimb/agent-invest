package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.extensions.model.openai.dto.OpenAIResponse;
import io.agentscope.extensions.model.openai.formatter.OpenAIResponseParser;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentScopeUsageMapperTest {
    @Test
    void openAiResponseKeepsCacheAndReasoningSubsetsWithoutChangingTotals() throws Exception {
        assertThat(parse("""
                {"prompt_tokens":100,"completion_tokens":20,
                 "prompt_tokens_details":{"cached_tokens":60,"cache_write_tokens":10},
                 "completion_tokens_details":{"reasoning_tokens":15}}
                """)).isEqualTo(new TokenUsage(100, 20, 60, 10, 15, 0));
    }

    @Test
    void deepSeekCacheHitFieldTakesPrecedenceOverCompatibleDetails() throws Exception {
        assertThat(parse("""
                {"prompt_tokens":100,"completion_tokens":20,"prompt_cache_hit_tokens":80,
                 "prompt_tokens_details":{"cached_tokens":60}}
                """)).isEqualTo(new TokenUsage(100, 20, 80, 0, 0, 0));
    }

    @Test
    void absentBreakdownsKeepSdkZeroSemanticsWhileAbsentUsageStaysNull() throws Exception {
        assertThat(parse("{\"prompt_tokens\":100,\"completion_tokens\":20}"))
                .isEqualTo(new TokenUsage(100, 20, 0, 0, 0, 0));
        assertThat(parse("null")).isNull();
        assertThat(new TokenUsage(100, 20).cachedTokens()).isNull();
    }

    private TokenUsage parse(String usageJson) throws Exception {
        String json = """
                {"id":"usage-test","object":"chat.completion","model":"test",
                 "choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}],
                 "usage":%s}
                """.formatted(usageJson);
        var response = new ObjectMapper().readValue(json, OpenAIResponse.class);
        var parsed = new OpenAIResponseParser().parseResponse(response, Instant.now());
        return AgentScopeUsageMapper.toTokenUsage(parsed.getUsage());
    }
}
