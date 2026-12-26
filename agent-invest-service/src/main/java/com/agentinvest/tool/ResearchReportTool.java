package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.sentiment.SentimentDataService;
import com.stock.crawler.model.ResearchReport;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 券商研报查询工具
 *
 * 供 AgentScope ReActAgent 调用，查询指定股票的券商研报。
 * 数据来自 stock-crawler 的 ResearchReportService（东方财富研报 API），
 * 通过 SentimentDataService 提供 Redis 缓存（12小时有效期）。
 *
 * 研报数据包含：标题、发布日期、券商机构、研究员、评级、预测EPS/PE 等。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@AgentToolBinding(AgentToolIds.RESEARCH_REPORT)
public class ResearchReportTool {

    private final SentimentDataService sentimentDataService;

    /**
     * 查询股票券商研报
     *
     * @param stockCode 股票代码
     * @param limit     返回最多条数（最大 20）
     * @return 格式化研报 Markdown 文本
     */
    @Tool(name = "get_research_reports",
          description = "查询指定股票的券商研报，包含发布日期、券商机构、评级、研究员、预测EPS/PE等信息，数据有12小时缓存。输入股票代码（如600519）")
    public ToolResultBlock getResearchReports(
            @ToolParam(name = "stockCode", description = "股票代码，支持纯代码（如600519）或带前缀（如sh600519、sz000001）") String stockCode,
            @ToolParam(name = "limit", description = "返回最多几条研报，范围 1~20，默认 10") int limit) {

        if (stockCode == null || stockCode.isBlank()) {
            return AgentToolResult.error("错误：股票代码不能为空");
        }
        if (!AgentToolInput.isValidStockCode(stockCode)) {
            return AgentToolResult.error("错误：股票代码格式无效，请使用 6 位代码或 sh/sz 前缀");
        }

        String normalizedCode = StockCodeNormalizer.stripExchangePrefix(stockCode);
        int safeLimit = limit <= 0 ? 10 : limit;
        if (safeLimit > 20) {
            return AgentToolResult.error("错误：研报数量范围为 1~20");
        }

        log.debug("research_report_tool_call stockCode={} limit={}", normalizedCode, safeLimit);

        try {
            List<ResearchReport> reports = sentimentDataService.getResearchReports(normalizedCode);

            if (reports == null || reports.isEmpty()) {
                return AgentToolResult.success("暂无 " + stockCode + " 的券商研报数据");
            }

            // 限制返回数量
            List<ResearchReport> limited = reports.size() > safeLimit
                    ? reports.subList(0, safeLimit)
                    : reports;

            return AgentToolResult.success(ToolOutputSecurity.wrapUntrusted(
                    "research-reports",
                    formatReports(stockCode, limited)));
        } catch (RuntimeException ex) {
            log.warn("research_report_tool_failed stockCode={} errorType={}",
                    normalizedCode, ex.getClass().getSimpleName());
            return AgentToolResult.error("研报查询失败，请稍后重试");
        }
    }

    // ==================== 私有辅助方法 ====================

    /**
     * 格式化研报为 Markdown 文本
     */
    private String formatReports(String stockCode, List<ResearchReport> reports) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("## %s 券商研报（共 %d 条）\n\n", stockCode, reports.size()));

        // Markdown 表格格式
        sb.append("| # | 发布日期 | 券商 | 评级 | 研究员 | 预测EPS | 标题 |\n");
        sb.append("|---|----------|------|------|--------|---------|------|\n");

        for (int i = 0; i < reports.size(); i++) {
            ResearchReport r = reports.get(i);
            sb.append(String.format("| %d | %s | %s | %s | %s | %s | %s |\n",
                    i + 1,
                    safeText(r.getPublishDate(), "-"),
                    safeText(r.getOrgSName(), "-"),
                    safeText(r.getEmRatingName(), "-"),
                    safeText(truncate(r.getResearcher(), 15), "-"),
                    safeText(r.getPredictThisYearEps(), "-"),
                    safeText(truncate(r.getTitle(), 30), "无标题")
            ));
        }

        // 补充详细信息（前3条）
        int detailCount = Math.min(3, reports.size());
        if (detailCount > 0) {
            sb.append("\n### 详细信息\n\n");
            for (int i = 0; i < detailCount; i++) {
                ResearchReport r = reports.get(i);
                sb.append(String.format("**%d. %s**\n", i + 1, safeText(r.getTitle(), "无标题")));
                sb.append(String.format("- 券商: %s | 研究员: %s\n",
                        safeText(r.getOrgSName(), "-"), safeText(r.getResearcher(), "-")));
                sb.append(String.format("- 评级: %s | 发布日期: %s\n",
                        safeText(r.getEmRatingName(), "-"), safeText(r.getPublishDate(), "-")));
                if (r.getPredictThisYearEps() != null || r.getPredictThisYearPe() != null) {
                    sb.append(String.format("- 预测EPS: %s | 预测PE: %s\n",
                            safeText(r.getPredictThisYearEps(), "-"),
                            safeText(r.getPredictThisYearPe(), "-")));
                }
                if (r.getIndustry() != null) {
                    sb.append(String.format("- 行业: %s\n", r.getIndustry()));
                }
                sb.append("\n");
            }
        }

        return sb.toString();
    }

    private String safeText(String text, String defaultValue) {
        return (text != null && !text.isBlank()) ? text : defaultValue;
    }

    private String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength) + "...";
    }
}
