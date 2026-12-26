package com.agentinvest.research;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.infrastructure.agentscope.ObservedAnalysisModel;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.LlmProviderPort;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.util.AgentConstants;
import com.agentinvest.research.ResearchConstants;
import com.agentinvest.agent.util.JsonUtils;
import com.agentinvest.common.util.StockCodeValidator;
import com.agentinvest.common.util.StringUtils;
import com.agentinvest.market.MarketNewsService;
import com.agentinvest.research.model.ResearchItem;
import com.stock.crawler.model.MarketNewsItem;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class ResearchDataFetcher {

    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MarketNewsService marketNewsService;
    private final LlmProviderPort llmProviderPort;
    private final LlmUsageRecorderPort usageRecorder;

    public List<ResearchItem> fetchFromFixedSource(AnalysisContext context) {
        context.checkExecutionBudget();
        String stockCode = context.getStockCode();
        String stockName = context.getStockName();
        if (!StockCodeValidator.isValid(stockCode)) {
            log.warn("research_fetch_fixed_source_invalid_stock_code stockCode={}", stockCode);
            return new ArrayList<>();
        }
        String keyword = StringUtils.isBlank(stockName) ? stockCode : stockName.trim();
        List<MarketNewsItem> rawItems = marketNewsService.listHotNews(keyword, ResearchConstants.FIXED_SOURCE_LIMIT);
        List<ResearchItem> result = new ArrayList<>();
        for (MarketNewsItem item : rawItems) {
            if (!matchesStock(item, stockCode, stockName)) {
                continue;
            }
            result.add(convertToResearchItem(item, ResearchConstants.SOURCE_FIXED));
        }
        return result;
    }

    public List<ResearchItem> fetchFromWeb(AnalysisContext context) {
        if (!StockCodeValidator.isValid(context.getStockCode())) {
            log.warn("research_fetch_web_invalid_stock_code stockCode={}", context.getStockCode());
            return new ArrayList<>();
        }
        List<String> queries = buildWebQueries(context);
        context.checkExecutionBudget();
        return crawlDomesticWebByQueries(queries, context);
    }

    private List<String> buildWebQueries(AnalysisContext context) {
        List<String> fallback = defaultQueries(context);
        if (!llmProviderPort.hasAvailableModel()) {
            return fallback;
        }
        String stockCode = StringUtils.safeText(context.getStockCode());
        String stockName = StringUtils.safeText(context.getStockName());
        StringBuilder output = new StringBuilder();
        String systemPrompt = """
                你是金融检索策略助手。请为"股票研报补洞"生成 3 条中文网页检索词。
                规则：
                1) 每条检索词必须包含股票名称或股票代码；
                2) 聚焦"研报/公告/机构评级/业绩解读"；
                3) 仅输出3行纯文本，不要编号，不要解释。
                """;
        String userPrompt = "股票代码=" + stockCode + "，股票名称=" + stockName +
                "，用户问题=" + StringUtils.safeText(context.getUserQuery());
        try {
            RoutedInvocation inv = llmProviderPort.resolveRoutedInvocation(context.getStrategyId(), AgentRole.RESEARCHER);
            java.util.List<Msg> messages = java.util.List.of(
                    Msg.builder().role(MsgRole.SYSTEM).textContent(systemPrompt).build(),
                    Msg.builder().role(MsgRole.USER).textContent(userPrompt).build()
            );
            // 路由模型已统一处理首响应前重试；外层重试会重开已输出流并污染检索词。
            new ObservedAnalysisModel(inv, context, AgentRole.RESEARCHER,
                    LlmUsageRecorderPort.InvocationKind.RESEARCH_QUERY, usageRecorder).stream(messages, null, null)
                        .timeout(Duration.ofSeconds(AgentConstants.LLM_STREAM_TIMEOUT_SECONDS))
                        .doOnNext(resp -> resp.getContent().forEach(block -> {
                            if (block instanceof TextBlock tb && tb.getText() != null) {
                                output.append(tb.getText());
                            }
                        }))
                        .blockLast();
            List<String> lines = output.toString().lines()
                    .map(String::trim)
                    .filter(line -> !line.isBlank())
                    .map(line -> line.replaceFirst("^[-*\\d.\\s]+", ""))
                    .filter(line -> !line.isBlank())
                    .distinct()
                    .limit(3)
                    .toList();
            if (lines.size() >= 2) {
                return lines;
            }
        } catch (RuntimeException ex) {
            context.checkExecutionBudget();
            log.warn("research_query_ai_failed stockCode={} message={}", stockCode, ex.getMessage());
        }
        return fallback;
    }

    private List<String> defaultQueries(AnalysisContext context) {
        String stockCode = StringUtils.safeText(context.getStockCode());
        String stockName = StringUtils.safeText(context.getStockName());
        String primary = stockName.isBlank() ? stockCode : stockName;
        return List.of(
                primary + " 最新研报 机构评级",
                primary + " 业绩快报 公告 解读",
                primary + " 券商观点 投资建议"
        );
    }

    private List<ResearchItem> crawlDomesticWebByQueries(List<String> queries, AnalysisContext context) {
        Set<String> dedup = ConcurrentHashMap.newKeySet();
        List<ResearchItem> result = new ArrayList<>();
        for (String query : queries) {
            context.checkExecutionBudget();
            List<MarketNewsItem> newsItems = marketNewsService.listHotNews(query, ResearchConstants.WEB_SEARCH_LIMIT);
            for (MarketNewsItem item : newsItems) {
                String key = (StringUtils.safeText(item.getTitle()) + "#" +
                        StringUtils.safeText(item.getUrl())).toLowerCase(Locale.ROOT);
                if (!dedup.add(key)) {
                    continue;
                }
                result.add(convertToResearchItem(item, ResearchConstants.SOURCE_DOMESTIC_WEB));
                if (result.size() >= ResearchConstants.WEB_SEARCH_LIMIT) {
                    return result;
                }
            }
        }
        return result;
    }

    private ResearchItem convertToResearchItem(MarketNewsItem item, String source) {
        return ResearchItem.builder()
                .source(source)
                .title(StringUtils.safeText(item.getTitle()))
                .summary(StringUtils.safeText(item.getContent()))
                .url(StringUtils.safeText(item.getUrl()))
                .publishedAt(parseDateTime(item.getTime()))
                .rawPayload(JsonUtils.toJsonSilently(item))
                .build();
    }

    private boolean matchesStock(MarketNewsItem item, String stockCode, String stockName) {
        String targetCode = stockCode == null ? "" : stockCode.toLowerCase(Locale.ROOT);
        String targetName = stockName == null ? "" : stockName.trim();
        String title = StringUtils.safeText(item.getTitle());
        String content = StringUtils.safeText(item.getContent());
        if (!targetName.isBlank() && (title.contains(targetName) || content.contains(targetName))) {
            return true;
        }
        return !targetCode.isBlank() && (title.toLowerCase(Locale.ROOT).contains(targetCode)
                || content.toLowerCase(Locale.ROOT).contains(targetCode));
    }

    private LocalDateTime parseDateTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            return LocalDateTime.parse(value, DATE_TIME_FORMATTER);
        } catch (DateTimeParseException _) {
        }
        try {
            return LocalDateTime.parse(value.replace("T", " "));
        } catch (DateTimeParseException _) {
        }
        try {
            return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .withZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime();
        } catch (DateTimeParseException _) {
        }
        try {
            return OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (DateTimeParseException _) {
            return null;
        }
    }
}
