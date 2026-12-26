package com.agentinvest.notification.channel.wecom;

import com.agentinvest.common.util.StringUtils;

public final class WeComMessageBuilder {

    private WeComMessageBuilder() {}

    public static String buildMarkdownMessage(
            String stockName,
            String stockCode,
            String sessionStatus,
            String summary,
            String detailUrl
    ) {
        boolean alert = "ALERT".equals(sessionStatus);
        boolean report = "REPORT".equals(sessionStatus);
        boolean riskScan = "RISK_SCAN".equals(sessionStatus);
        boolean monitoring = report || riskScan;
        boolean completed = "COMPLETED".equals(sessionStatus);
        String statusIcon = riskScan ? "\u26A0\uFE0F" : (report ? "\uD83D\uDCCB" : (alert ? "\u26A0\uFE0F" : (completed ? "\u2705" : "\u274C")));
        String statusText = riskScan ? "风险扫描" : (report ? "日报生成" : (alert ? "预警触发" : (completed ? "分析完成" : "分析失败")));
        String displaySummary = StringUtils.truncateWithEllipsis(summary, monitoring ? 800 : 300);

        StringBuilder sb = new StringBuilder();
        sb.append("## ").append(statusIcon).append(riskScan ? " 开盘前风险扫描" : (report ? " 自选股日报" : (alert ? " 股票预警" : " 股票分析"))).append(statusText)
                .append(" — ").append(stockName).append(" (").append(stockCode).append(")\n");
        sb.append("> **状态**: ").append(statusIcon).append(" ").append(statusText).append("\n");

        if (displaySummary != null && !displaySummary.isBlank()) {
            sb.append("> **摘要**: ").append(displaySummary).append("\n");
        }

        if (detailUrl != null && !detailUrl.isBlank()) {
            sb.append("> [查看详情](").append(detailUrl).append(")");
        }

        return """
                {
                  "msgtype": "markdown",
                  "markdown": {
                    "content": %s
                  }
                }
                """.formatted(StringUtils.escapeJson(sb.toString()));
    }
}
