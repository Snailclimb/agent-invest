package com.agentinvest.agent.core.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 从本轮成功的内置行情工具快照中提取有限事实，供 Prompt 与后处理共用。 */
public final class QuoteEvidenceFacts {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern CODE = Pattern.compile("(?m)^- \\*\\*股票\\*\\*: [^\\r\\n]*[（(]((?:sh|sz|bj)?[0-9]{6})[）)]", Pattern.CASE_INSENSITIVE);
    private static final Map<String, String> LABELS = Map.of(
            "price", "最新价", "changePercent", "涨跌幅", "pe", "市盈率(PE)");

    private QuoteEvidenceFacts() {}

    public record Evidence(String evidenceId, String stockCode, String capturedAt, Map<String, BigDecimal> values) {
        public Evidence { values = Map.copyOf(values); }
    }

    public static List<Evidence> collect(AnalysisContext context) {
        List<Evidence> facts = new ArrayList<>();
        for (ToolEvidenceSnapshot snapshot : context.getToolEvidenceSnapshots()) {
            if (snapshot == null || !"get_stock_quote".equals(snapshot.getToolName())
                    || !"SUCCESS".equals(snapshot.getStatus()) || Boolean.TRUE.equals(snapshot.getOutputTruncated())
                    || snapshot.getToolCallId() == null || snapshot.getRoleCode() == null) continue;
            String text = decodeText(snapshot.getOutput());
            var code = CODE.matcher(text);
            if (!code.find() || !sameStock(code.group(1), context.getStockCode())) continue;
            Map<String, BigDecimal> values = new LinkedHashMap<>();
            LABELS.forEach((field, label) -> {
                var matcher = Pattern.compile("(?m)^- \\*\\*" + Pattern.quote(label)
                        + "\\*\\*[:：]\\s*([+-]?[0-9]+(?:\\.[0-9]+)?)(?:\\s|%|$)").matcher(text);
                if (matcher.find()) values.put(field, new BigDecimal(matcher.group(1)));
            });
            if (values.isEmpty()) continue;
            facts.add(new Evidence(snapshot.getRoleCode() + ":" + snapshot.getToolCallId(),
                    code.group(1), snapshot.getCompletedAt() == null ? null : snapshot.getCompletedAt().toString(), values));
        }
        return List.copyOf(facts);
    }

    public static boolean sameStock(String left, String right) {
        if (left == null || right == null) return false;
        String a = left.trim().toLowerCase(java.util.Locale.ROOT);
        String b = right.trim().toLowerCase(java.util.Locale.ROOT);
        if (!a.matches("(?:sh|sz|bj)?[0-9]{6}") || !b.matches("(?:sh|sz|bj)?[0-9]{6}")) return false;
        return a.length() == b.length() ? a.equals(b) : a.substring(a.length() - 6).equals(b.substring(b.length() - 6));
    }

    private static String decodeText(String value) {
        if (value == null) return "";
        if (value.startsWith("\"")) {
            try { return JSON.readValue(value, String.class); }
            catch (Exception ignored) { return ""; } // 非完整 JSON 字符串不能作为核验依据。
        }
        return value;
    }
}
