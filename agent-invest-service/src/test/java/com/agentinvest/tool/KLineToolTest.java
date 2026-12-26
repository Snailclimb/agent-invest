package com.agentinvest.tool;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.stock.crawler.model.KLineData;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class KLineToolTest {

    @Test
    void getKLineData_rejectsUnknownPeriodBeforeCallingMarketData() {
        MarketDataService marketDataService = mock(MarketDataService.class);
        KLineTool tool = new KLineTool(marketDataService);

        ToolResultBlock result = tool.getKLineData("600519", "year", 30);

        assertThat(result.getState()).isEqualTo(ToolResultState.ERROR);
        assertThat(text(result)).contains("day/week/month");
        verifyNoInteractions(marketDataService);
    }

    @Test
    void getKLineData_rejectsExcessiveMonthlyBars() {
        MarketDataService marketDataService = mock(MarketDataService.class);

        ToolResultBlock result = new KLineTool(marketDataService)
                .getKLineData("600519", "month", 61);

        assertThat(result.getState()).isEqualTo(ToolResultState.ERROR);
        assertThat(text(result)).contains("month").contains("60");
        verifyNoInteractions(marketDataService);
    }

    @Test
    void getKLineData_disclosesStaleFallbackMetadata() {
        MarketDataService marketDataService = mock(MarketDataService.class);
        KLineData kline = KLineData.builder()
                .code("sh600519")
                .date(LocalDate.of(2026, 7, 25))
                .open(BigDecimal.TEN)
                .high(BigDecimal.TEN)
                .low(BigDecimal.TEN)
                .close(BigDecimal.TEN)
                .volume(100L)
                .period("day")
                .build();
        when(marketDataService.getKLineDataResult("600519", "day", 30))
                .thenReturn(KLineQueryResult.stale(List.of(kline), "redis-stale"));

        ToolResultBlock result = new KLineTool(marketDataService)
                .getKLineData("600519", "day", 30);

        assertThat(result.getState()).isEqualTo(ToolResultState.SUCCESS);
        assertThat(text(result))
                .contains("降级缓存")
                .contains("2026-07-25")
                .contains("redis-stale");
    }

    private String text(ToolResultBlock result) {
        return result.getOutput().stream()
                .filter(TextBlock.class::isInstance)
                .map(TextBlock.class::cast)
                .map(TextBlock::getText)
                .reduce("", String::concat);
    }
}
