package com.agentinvest.common.util;

/**
 * 字符串工具类
 * 提供常用的字符串处理方法
 * 从 agent-invest-agent 迁移至 common，供各模块复用
 */
public final class StringUtils {

    private StringUtils() {
        // 工具类禁止实例化
    }

    /**
     * 安全获取字符串（null 转为空字符串，并去除首尾空白）
     */
    public static String safeText(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * 判断字符串是否为空或空白
     */
    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 判断字符串是否非空且非空白
     */
    public static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * 截断字符串到指定长度
     */
    public static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    /**
     * 截断字符串并添加省略号
     */
    public static String truncateWithEllipsis(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        if (maxLength <= 3) {
            return value.substring(0, maxLength);
        }
        return value.substring(0, maxLength - 3) + "...";
    }

    /**
     * JSON 字符串转义：对文本进行 JSON 安全编码并用双引号包裹。
     * 处理反斜杠、双引号、换行、回车、制表符。
     */
    public static String escapeJson(String text) {
        if (text == null) {
            return "\"\"";
        }
        return "\"" + text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t")
                + "\"";
    }
}
