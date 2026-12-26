package com.agentinvest.notification.channel.feishu;

import com.agentinvest.common.util.StringUtils;

public final class FeishuMessageBuilder {

    private FeishuMessageBuilder() {}

    public static String buildCardMessage(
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
        String headerContent = monitoring
                ? (riskScan ? "\u26A0\uFE0F 开盘前风险扫描 — " : "\uD83D\uDCCB 自选股日报 — ")
                        + stockName + " (" + stockCode + ")"
                : (alert
                        ? "\u26A0\uFE0F 股票预警触发 — " + stockName + " (" + stockCode + ")"
                        : "\uD83D\uDCCA 股票分析完成 — " + stockName + " (" + stockCode + ")");
        String templateColor = riskScan ? "orange" : (report ? "blue" : (alert ? "orange" : (completed ? "blue" : "red")));
        String statusIcon = riskScan ? "\u26A0\uFE0F" : (report ? "\uD83D\uDCCB" : (alert ? "\u26A0\uFE0F" : (completed ? "\u2705" : "\u274C")));
        String statusText = riskScan ? "风险扫描" : (report ? "日报生成" : (alert ? "预警触发" : (completed ? "分析完成" : "分析失败")));
        String displaySummary = StringUtils.truncateWithEllipsis(summary, monitoring ? 800 : 300);

        StringBuilder elements = new StringBuilder();
        elements.append(elementMd("**状态**: " + statusIcon + " " + statusText));
        if (displaySummary != null && !displaySummary.isBlank()) {
            elements.append(",").append(elementMd("**摘要**: " + displaySummary));
        }
        if (detailUrl != null && !detailUrl.isBlank()) {
            elements.append(",").append(elementAction(detailUrl));
        }

        return """
                {
                  "msg_type": "interactive",
                  "card": {
                    "header": {
                      "title": { "tag": "plain_text", "content": %s },
                      "template": "%s"
                    },
                    "elements": [%s]
                  }
                }
                """.formatted(StringUtils.escapeJson(headerContent), templateColor, elements);
    }

    private static String elementMd(String text) {
        return "{ \"tag\": \"div\", \"text\": { \"tag\": \"lark_md\", \"content\": %s } }"
                .formatted(StringUtils.escapeJson(text));
    }

    private static String elementAction(String url) {
        return """
                { "tag": "action", "actions": [
                  { "tag": "button", "text": { "tag": "plain_text", "content": "\\u67E5\\u770B\\u8BE6\\u60C5" },
                    "url": %s, "type": "primary" }
                ] }
                """.formatted(StringUtils.escapeJson(url));
    }
}
