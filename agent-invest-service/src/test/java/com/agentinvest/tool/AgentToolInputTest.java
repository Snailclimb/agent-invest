package com.agentinvest.tool;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentToolInputTest {

    @Test
    void acceptsOnlyDocumentedAStockCodeFormats() {
        assertThat(AgentToolInput.isValidStockCode("600519")).isTrue();
        assertThat(AgentToolInput.isValidStockCode("sh600519")).isTrue();
        assertThat(AgentToolInput.isValidStockCode("SZ000001")).isTrue();

        assertThat(AgentToolInput.isValidStockCode("600519.SH")).isFalse();
        assertThat(AgentToolInput.isValidStockCode("hk00700")).isFalse();
        assertThat(AgentToolInput.isValidStockCode("../600519")).isFalse();
        assertThat(AgentToolInput.isValidStockCode("https://example.com")).isFalse();
    }
}
