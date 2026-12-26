package com.agentinvest.tool;

import com.agentinvest.market.MarketDataService;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StockQuoteToolTest {

    @Test
    void registeredQuoteToolRejectsExtraArgumentsBeforeQueryingMarketData() {
        MarketDataService market = mock(MarketDataService.class);
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new StockQuoteTool(market));
        var schema = toolkit.getToolSchemas().getFirst();
        assertThat(schema.getStrict()).isTrue();
        assertThat(schema.getParameters()).containsEntry("additionalProperties", false);

        var rejected = callQuote(toolkit, Map.of("stockCode", "600519", "currency", "USD"));
        assertThat(text(rejected)).contains("currency");
        verifyNoInteractions(market);

        var accepted = callQuote(toolkit, Map.of("stockCode", "600519"));
        assertThat(text(accepted)).contains("600519");
        verify(market).getQuote("600519");
    }

    private ToolResultBlock callQuote(Toolkit toolkit, Map<String, Object> input) {
        var call = new ToolUseBlock("quote-test", "get_stock_quote", input);
        return toolkit.callTool(ToolCallParam.builder().toolUseBlock(call).input(input).build()).block();
    }

    @Test
    void upstreamFailureProducesErrorStateWithoutLeakingDetails() {
        MarketDataService marketDataService = mock(MarketDataService.class);
        when(marketDataService.getQuote("600519"))
                .thenThrow(new IllegalStateException("https://secret.example?token=abc"));

        ToolResultBlock result = new StockQuoteTool(marketDataService).getQuote("600519");

        assertThat(result.getState()).isEqualTo(ToolResultState.ERROR);
        assertThat(text(result))
                .contains("行情查询失败")
                .doesNotContain("secret.example")
                .doesNotContain("token=abc");
    }

    @Test
    void invalidStockCodeProducesErrorState() {
        ToolResultBlock result = new StockQuoteTool(mock(MarketDataService.class)).getQuote(" ");

        assertThat(result.getState()).isEqualTo(ToolResultState.ERROR);
        assertThat(text(result)).contains("股票代码不能为空");
    }

    @Test
    void unsupportedStockCodeFormatIsRejectedBeforeCallingMarketData() {
        MarketDataService marketDataService = mock(MarketDataService.class);

        ToolResultBlock result = new StockQuoteTool(marketDataService)
                .getQuote("https://example.com?token=abc");

        assertThat(result.getState()).isEqualTo(ToolResultState.ERROR);
        assertThat(text(result)).contains("股票代码格式");
        verifyNoInteractions(marketDataService);
    }

    @Test
    void formattedToolOutputRemainsConsumableByEvidenceChecks() {
        MarketDataService marketDataService = mock(MarketDataService.class);
        org.mockito.Mockito.when(marketDataService.getQuote("sz002594")).thenReturn(
                com.stock.crawler.model.StockQuote.builder().code("sz002594").name("比亚迪")
                        .volume(25000L).price(new java.math.BigDecimal("94.77"))
                        .changePercent(new java.math.BigDecimal("-2.30"))
                        .pe(new java.math.BigDecimal("20.00")).build());
        var context = com.agentinvest.agent.core.model.AnalysisContext.builder().stockCode("sz002594").build();
        String output = text(new StockQuoteTool(marketDataService).getQuote("sz002594"));
        assertThat(output).contains("25000 股");
        context.completeToolEvidence(com.agentinvest.agent.core.model.AgentRole.RESEARCHER, "quote-test",
                "get_stock_quote", output, true);
        var evidence = com.agentinvest.agent.core.model.QuoteEvidenceFacts.collect(context);
        assertThat(evidence).hasSize(1);
        assertThat(evidence.getFirst().values().get("price")).isEqualByComparingTo("94.77");
        assertThat(evidence.getFirst().values().get("changePercent")).isEqualByComparingTo("-2.30");
        assertThat(evidence.getFirst().values().get("pe")).isEqualByComparingTo("20");
    }

    private String text(ToolResultBlock result) {
        return result.getOutput().stream()
                .filter(TextBlock.class::isInstance)
                .map(TextBlock.class::cast)
                .map(TextBlock::getText)
                .reduce("", String::concat);
    }
}
