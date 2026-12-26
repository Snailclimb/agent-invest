package com.agentinvest.tool;

import java.util.regex.Pattern;

/**
 * 把新闻、研报、股吧和 MCP 等外部内容标记为不可信数据，避免内容伪装成系统指令。
 */
public final class ToolOutputSecurity {

    private static final String DEFAULT_SOURCE = "external";
    private static final Pattern UNSAFE_SOURCE_CHARACTER = Pattern.compile("[^A-Za-z0-9_.:-]");

    private ToolOutputSecurity() {
    }

    public static String wrapUntrusted(String source, String content) {
        String safeSource = source == null
                ? ""
                : UNSAFE_SOURCE_CHARACTER.matcher(source).replaceAll("");
        if (safeSource.isBlank()) {
            safeSource = DEFAULT_SOURCE;
        }
        return "<untrusted_external_data source=\"" + safeSource + "\">\n"
                + escapeXml(content)
                + "\n</untrusted_external_data>";
    }

    private static String escapeXml(String content) {
        if (content == null) {
            return "";
        }
        return content
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
