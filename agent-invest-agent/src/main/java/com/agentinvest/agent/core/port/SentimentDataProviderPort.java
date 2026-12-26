package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.AnalysisContext;

/**
 * 舆情数据端口（ACL）。
 * 实现由业务模块提供，Agent 核心仅依赖抽象能力。
 */
public interface SentimentDataProviderPort {

    void enrichContext(AnalysisContext context);

    String getResearchReportsMarkdown(AnalysisContext context);

    String getGubaPostsText(AnalysisContext context);
}
