package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.news.NewsSearchResult;
import com.agentinvest.news.NewsSearchService;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 资讯搜索工具（博查 Bocha）
 *
 * 供 AgentScope ReActAgent 调用，搜索 A 股相关新闻资讯。
 * 数据来自可配置资讯搜索 Provider，默认配置为 Redis 缓存 30 分钟。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@AgentToolBinding(AgentToolIds.NEWS_SEARCH)
public class NewsSearchTool {

    private static final Set<String> SUPPORTED_FRESHNESS =
            Set.of("noLimit", "oneDay", "oneWeek", "oneMonth");

    private static final String TOOL_DESCRIPTION =
            "搜索指定股票的最新新闻资讯，返回新闻标题、摘要、来源和发布时间，搜索结果按系统配置缓存，默认30分钟。"
                    + "输入搜索关键词（如\"贵州茅台 最新消息\"、\"宁德时代 业绩\"）和时间范围";

    private final NewsSearchService newsSearchService;

    @Tool(name = "search_stock_news", description = TOOL_DESCRIPTION)
    public ToolResultBlock searchStockNews(
            @ToolParam(name = "query", description = "搜索关键词，如\"贵州茅台 最新消息\"、\"宁德时代 业绩预告\"、\"比亚迪 新能源\"") String query,
            @ToolParam(name = "freshness", description = "时间范围：noLimit(不限)、oneDay(一天内)、oneWeek(一周内)、oneMonth(一月内)，默认 oneWeek") String freshness,
            @ToolParam(name = "limit", description = "返回最多几条新闻，范围 1~20，默认 10") int limit,
            AnalysisContext context) {

        if (query == null || query.isBlank()) {
            return AgentToolResult.error("错误：搜索关键词不能为空");
        }

        String safeFreshness = (freshness == null || freshness.isBlank())
                ? "oneWeek"
                : freshness.trim();
        if (!SUPPORTED_FRESHNESS.contains(safeFreshness)) {
            return AgentToolResult.error(
                    "错误：时间范围仅支持 noLimit/oneDay/oneWeek/oneMonth");
        }
        int safeLimit = limit <= 0 ? 10 : limit;
        if (safeLimit > 20) {
            return AgentToolResult.error("错误：新闻数量范围为 1~20");
        }
        String provider = context != null ? context.getSearchProvider() : null;

        log.debug("news_search_tool_call freshness={} limit={} provider={}",
                safeFreshness, safeLimit, provider);

        try {
            List<NewsSearchResult> results = newsSearchService.search(query, safeFreshness, safeLimit, provider);

            if (results.isEmpty()) {
                return AgentToolResult.success("未找到与 \"" + query + "\" 相关的新闻资讯");
            }

            return AgentToolResult.success(
                    ToolOutputSecurity.wrapUntrusted("news", formatResults(results)));

        } catch (RuntimeException ex) {
            log.warn("news_search_tool_failed errorType={}",
                    ex.getClass().getSimpleName());
            return AgentToolResult.error("资讯搜索失败，请稍后重试");
        }
    }

    private String formatResults(List<NewsSearchResult> results) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("## 资讯搜索结果（共 %d 条）\n\n", results.size()));

        for (int i = 0; i < results.size(); i++) {
            NewsSearchResult r = results.get(i);
            sb.append(String.format("### %d. %s\n", i + 1, safeText(r.getTitle(), "无标题")));
            if (r.getProvider() != null && !r.getProvider().isBlank()) {
                sb.append(String.format("- 数据提供商: %s\n", r.getProvider()));
            }
            if (r.getSource() != null && !r.getSource().isBlank()) {
                sb.append(String.format("- 来源: %s", r.getSource()));
                if (r.getPublishDate() != null && !r.getPublishDate().isBlank()) {
                    sb.append(String.format(" | 时间: %s", r.getPublishDate()));
                }
                sb.append("\n");
            }
            if (r.getSnippet() != null && !r.getSnippet().isBlank()) {
                String snippet = r.getSnippet().length() > 300
                        ? r.getSnippet().substring(0, 300) + "..."
                        : r.getSnippet();
                sb.append(String.format("- 摘要: %s\n", snippet));
            }
            if (r.getUrl() != null && !r.getUrl().isBlank()) {
                sb.append(String.format("- 链接: %s\n", r.getUrl()));
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    private String safeText(String text, String defaultValue) {
        return (text != null && !text.isBlank()) ? text : defaultValue;
    }
}
