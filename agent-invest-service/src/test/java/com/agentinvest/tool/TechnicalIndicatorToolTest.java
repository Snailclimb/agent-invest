package com.agentinvest.tool;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.TechnicalIndicatorResult;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TechnicalIndicatorToolTest {

    @Test
    void rejectsRequestsBelowRequiredWarmupBars() {
        MarketDataService marketDataService = mock(MarketDataService.class);

        ToolResultBlock result = new TechnicalIndicatorTool(marketDataService)
                .getTechnicalIndicators("600519", 30);

        assertThat(result.getState()).isEqualTo(ToolResultState.ERROR);
        assertThat(text(result)).contains("60~250");
        verifyNoInteractions(marketDataService);
    }

    @Test
    void reportsInsufficientBarsWithoutInventingIndicators() {
        MarketDataService marketDataService = mock(MarketDataService.class);
        when(marketDataService.getTechnicalIndicatorResult("600519", 60))
                .thenReturn(TechnicalIndicatorResult.insufficient(
                        60, 42, 60, false, "eastmoney", null));

        ToolResultBlock result = new TechnicalIndicatorTool(marketDataService)
                .getTechnicalIndicators("600519", 60);

        assertThat(result.getState()).isEqualTo(ToolResultState.SUCCESS);
        assertThat(text(result))
                .contains("样本不足")
                .contains("实际 42 根")
                .doesNotContain("KDJ");
    }

    private String text(ToolResultBlock result) {
        return result.getOutput().stream()
                .filter(TextBlock.class::isInstance)
                .map(TextBlock.class::cast)
                .map(TextBlock::getText)
                .reduce("", String::concat);
    }
}
