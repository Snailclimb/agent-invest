package com.agentinvest.sentiment;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.SentimentDataProviderPort;
import com.agentinvest.sentiment.model.GubaPostWithComments;
import com.stock.crawler.model.GubaPost;
import com.stock.crawler.model.ResearchReport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 舆情数据提供者实现
 * 为 Agent 模块提供舆情数据访问能力
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SentimentDataProviderImpl implements SentimentDataProviderPort {

    private final SentimentDataService sentimentDataService;

    @Override
    public void enrichContext(AnalysisContext context) {
        String stockCode = context.getStockCode();
        log.info("enriching_sentiment_data stockCode={}", stockCode);

        try {
            // 获取研报数据
            List<ResearchReport> reports = sentimentDataService.getResearchReports(stockCode);
            context.setResearchReports(reports);

            // 获取股吧帖子数据
            List<GubaPostWithComments> postsWithComments = sentimentDataService.getGubaPosts(stockCode);
            // 转换为简单的 GubaPost 列表（AnalysisContext 中使用）
            List<GubaPost> posts = postsWithComments.stream()
                    .map(GubaPostWithComments::getPost)
                    .collect(Collectors.toList());
            context.setGubaPosts(posts);

            // 生成舆情摘要
            String researchSummary = sentimentDataService.formatResearchReportsToMarkdown(reports);
            String gubaSummary = sentimentDataService.formatGubaPostsToText(postsWithComments);
            String sentimentSummary = buildSentimentSummary(researchSummary, gubaSummary);
            context.setSentimentSummary(sentimentSummary);

            context.setSentimentDataStatus("READY");
            log.info("sentiment_data_enriched stockCode={} reports={} posts={}", 
                    stockCode, reports.size(), posts.size());

        } catch (Exception e) {
            log.error("enrich_sentiment_data_failed stockCode={} message={}", stockCode, e.getMessage(), e);
            context.setSentimentDataStatus("UNAVAILABLE");
            context.setSentimentSummary("舆情数据获取失败，无法提供相关分析");
        }
    }

    /**
     * 构建舆情摘要文本
     */
    private String buildSentimentSummary(String researchSummary, String gubaSummary) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 券商研报\n\n");
        sb.append(researchSummary);
        sb.append("\n\n## 股吧舆情\n\n");
        sb.append(gubaSummary);
        return sb.toString();
    }

    @Override
    public String getResearchReportsMarkdown(AnalysisContext context) {
        List<ResearchReport> reports = context.getResearchReports();
        if (reports == null || reports.isEmpty()) {
            return "暂无研报数据";
        }
        return sentimentDataService.formatResearchReportsToMarkdown(reports);
    }

    @Override
    public String getGubaPostsText(AnalysisContext context) {
        String stockCode = context.getStockCode();
        List<GubaPostWithComments> postsWithComments = sentimentDataService.getGubaPosts(stockCode);
        if (postsWithComments == null || postsWithComments.isEmpty()) {
            return "暂无股吧舆情数据";
        }
        return sentimentDataService.formatGubaPostsToText(postsWithComments);
    }
}
