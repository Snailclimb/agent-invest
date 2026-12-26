package com.agentinvest.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.news.NewsSearchResult;
import com.agentinvest.news.NewsSearchService;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.Toolkit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NewsSearchToolTest {

    @Test
    void searchStockNewsIncludesConfiguredProviderInAgentEvidence() {
        NewsSearchService newsSearchService = mock(NewsSearchService.class);
        when(newsSearchService.search("贵州茅台", "oneWeek", 10, null))
                .thenReturn(List.of(NewsSearchResult.builder()
                        .title("贵州茅台发布公告")
                        .source("上海证券报")
                        .provider("tavily")
                        .build()));

        ToolResultBlock output = new NewsSearchTool(newsSearchService)
                .searchStockNews("贵州茅台", "oneWeek", 10, null);

        assertThat(output.getState()).isEqualTo(ToolResultState.SUCCESS);
        assertThat(text(output))
                .contains("数据提供商: tavily")
                .contains("<untrusted_external_data source=\"news\">");
    }

    @Test
    void rejectsUnknownFreshnessBeforeCallingProvider() {
        NewsSearchService newsSearchService = mock(NewsSearchService.class);

        ToolResultBlock output = new NewsSearchTool(newsSearchService)
                .searchStockNews("贵州茅台", "yesterday", 10, null);

        assertThat(output.getState()).isEqualTo(ToolResultState.ERROR);
        assertThat(text(output)).contains("noLimit/oneDay/oneWeek/oneMonth");
        verifyNoInteractions(newsSearchService);
    }

    @Test
    void agentScopeRuntimeContextInjectsStrategyProviderAcrossToolScheduler() {
        NewsSearchService newsSearchService = mock(NewsSearchService.class);
        when(newsSearchService.search("贵州茅台", "oneWeek", 10, "TAVILY"))
                .thenReturn(List.of());
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new NewsSearchTool(newsSearchService));
        AnalysisContext analysisContext = AnalysisContext.builder()
                .searchProvider("TAVILY")
                .build();
        RuntimeContext runtimeContext = RuntimeContext.builder()
                .put(AnalysisContext.class, analysisContext)
                .build();
        ToolUseBlock toolCall = new ToolUseBlock(
                "news-call-1",
                "search_stock_news",
                Map.of("query", "贵州茅台", "freshness", "oneWeek", "limit", 10),
                "{\"query\":\"贵州茅台\",\"freshness\":\"oneWeek\",\"limit\":10}",
                null);

        List<ToolResultBlock> outputs = toolkit.callTools(
                List.of(toolCall), null, null, runtimeContext).block();

        assertThat(outputs).hasSize(1);
        assertThat(outputs.getFirst().getState())
                .as(text(outputs.getFirst()))
                .isEqualTo(ToolResultState.SUCCESS);
        verify(newsSearchService).search("贵州茅台", "oneWeek", 10, "TAVILY");
    }

    private String text(ToolResultBlock result) {
        return result.getOutput().stream()
                .filter(TextBlock.class::isInstance)
                .map(TextBlock.class::cast)
                .map(TextBlock::getText)
                .reduce("", String::concat);
    }
}
