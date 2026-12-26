package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.sentiment.SentimentDataService;
import com.agentinvest.sentiment.model.GubaPostWithComments;
import com.stock.crawler.model.GubaComment;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 股吧舆情数据查询工具
 *
 * 供 AgentScope ReActAgent 调用，专注于股吧热帖及热门评论数据：
 * - 股吧热帖及精选评论：来自 GubaService + Redis 1小时缓存
 * - 热帖 Top3 评论：综合热度排序的帖子完整评论 + Redis 1小时缓存
 *
 * 后台自动预爬取：用户添加自选股后通过 Redis Stream 触发 SentimentDataService.prefetchData()，
 * 最佳努力填充缓存；失败或消息过期时，工具读取仍可按需抓取。
 *
 * 注意：本工具专注于股吧舆情数据，不包含市场新闻和券商研报。
 * - 券商研报请使用 ResearchReportTool（get_research_reports）
 */
@Slf4j
@Component
@RequiredArgsConstructor
@AgentToolBinding(AgentToolIds.SENTIMENT)
public class SentimentTool {

    private final SentimentDataService sentimentDataService;

    /**
     * 查询指定股票的股吧热帖舆情（帖子列表 + 精选评论）
     * 数据来自 GubaService，Redis 缓存 1 小时；后台自选股触发自动预爬取
     *
     * @param stockCode 股票代码
     * @param limit     返回最多帖子数
     * @return 格式化股吧帖子文本
     */
    @Tool(name = "get_stock_sentiment",
          description = "查询指定股票的股吧热帖舆情，包含热门帖子列表（阅读量、评论数、点赞数）及高赞评论，数据有1小时缓存。输入股票代码（如600519）")
    public ToolResultBlock getStockSentiment(
            @ToolParam(name = "stockCode", description = "股票代码（如600519）") String stockCode,
            @ToolParam(name = "limit", description = "返回最多几条热帖，范围 1~20，默认 5") int limit) {

        if (stockCode == null || stockCode.isBlank()) {
            return AgentToolResult.error("错误：股票代码不能为空");
        }
        if (!AgentToolInput.isValidStockCode(stockCode)) {
            return AgentToolResult.error("错误：股票代码格式无效，请使用 6 位代码或 sh/sz 前缀");
        }

        String code = StockCodeNormalizer.stripExchangePrefix(stockCode);
        int safeLimit = limit <= 0 ? 5 : limit;
        if (safeLimit > 20) {
            return AgentToolResult.error("错误：热帖数量范围为 1~20");
        }

        log.debug("stock_sentiment_tool_call stockCode={} limit={}", code, safeLimit);

        try {
            List<GubaPostWithComments> posts = sentimentDataService.getGubaPosts(code);

            if (posts == null || posts.isEmpty()) {
                return AgentToolResult.success("暂无 " + code + " 相关的股吧舆情数据");
            }

            List<GubaPostWithComments> limited = posts.size() > safeLimit
                    ? posts.subList(0, safeLimit)
                    : posts;

            return AgentToolResult.success(ToolOutputSecurity.wrapUntrusted(
                    "guba-posts",
                    sentimentDataService.formatGubaPostsToText(limited)));
        } catch (RuntimeException ex) {
            log.warn("stock_sentiment_tool_failed stockCode={} errorType={}",
                    code, ex.getClass().getSimpleName());
            return AgentToolResult.error("个股舆情查询失败，请稍后重试");
        }
    }

    /**
     * 查询指定股票热度最高的前 3 个帖子的评论
     * 按阅读量（×10）+ 评论数（×5）+ 点赞数综合排序，每帖取 20 条评论，Redis 缓存 1 小时
     *
     * @param stockCode 股票代码
     * @return 格式化热帖评论文本
     */
    @Tool(name = "get_stock_guba_hot_comments",
          description = "查询指定股票股吧综合热度最高的前3个帖子评论，阅读/评论/点赞加权排序，每帖取20条评论，数据有1小时缓存。输入股票代码（如600519）")
    public ToolResultBlock getStockGubaHotComments(
            @ToolParam(name = "stockCode", description = "股票代码（如600519）") String stockCode) {

        if (stockCode == null || stockCode.isBlank()) {
            return AgentToolResult.error("错误：股票代码不能为空");
        }
        if (!AgentToolInput.isValidStockCode(stockCode)) {
            return AgentToolResult.error("错误：股票代码格式无效，请使用 6 位代码或 sh/sz 前缀");
        }

        String code = StockCodeNormalizer.stripExchangePrefix(stockCode);
        log.debug("stock_guba_hot_comments_call stockCode={}", code);

        try {
            List<GubaComment> comments = sentimentDataService.getTop3PostComments(code);

            if (comments == null || comments.isEmpty()) {
                return AgentToolResult.success("暂无 " + code + " 相关的股吧热帖评论");
            }

            return AgentToolResult.success(ToolOutputSecurity.wrapUntrusted(
                    "guba-comments",
                    formatGubaComments(code, comments)));
        } catch (RuntimeException ex) {
            log.warn("stock_guba_hot_comments_failed stockCode={} errorType={}",
                    code, ex.getClass().getSimpleName());
            return AgentToolResult.error("股吧热帖评论查询失败，请稍后重试");
        }
    }

    // ==================== 私有辅助方法 ====================

    private String formatGubaComments(String stockCode, List<GubaComment> comments) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("## 「%s」股吧热帖评论（共 %d 条）\n\n", stockCode, comments.size()));

        for (int i = 0; i < comments.size(); i++) {
            GubaComment c = comments.get(i);
            String content = c.getContent() != null
                    ? (c.getContent().length() > 150 ? c.getContent().substring(0, 150) + "..." : c.getContent())
                    : "（无内容）";
            sb.append(String.format("%d. %s", i + 1, content));
            if (c.getLikeCount() != null && c.getLikeCount() > 0) {
                sb.append(String.format("  *(赞 %d)*", c.getLikeCount()));
            }
            sb.append("\n");
        }

        return sb.toString();
    }
}
