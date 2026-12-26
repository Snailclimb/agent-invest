package com.agentinvest.agent.core.port;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 研报查询端口（ACL）。
 * Agent 核心只依赖该抽象，不关心具体数据来源与持久化实现。
 */
public interface ResearchReportQueryPort {

    List<ResearchReportSummary> listRecentByStockCode(String stockCode, Integer limit);

    record ResearchReportSummary(
            String stockCode,
            String stockName,
            String source,
            String title,
            String summary,
            String url,
            LocalDateTime publishedAt
    ) {
    }
}
