package com.agentinvest.common.util;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;

import java.util.regex.Pattern;

/**
 * 通用输入校验工具
 * 防止 XSS、SQL 注入等攻击
 */
public final class InputValidator {

    private InputValidator() {
    }

    // SQL 注入检测模式
    private static final Pattern SQL_INJECTION_PATTERN = Pattern.compile(
            "(?i)(\\b(SELECT|INSERT|UPDATE|DELETE|DROP|CREATE|ALTER|TRUNCATE|EXEC|UNION|OR|AND)\\b.*?[=;])|" +
            "([;'\"\\\\])|" +
            "(--)|" +
            "(/\\*.*?\\*/)"
    );

    // XSS 攻击检测模式
    private static final Pattern XSS_PATTERN = Pattern.compile(
            "(?i)(<script[^>]*>.*?</script>)|" +
            "(<[^>]+on\\w+\\s*=)|" +
            "(javascript:)|" +
            "(vbscript:)|" +
            "(<iframe)|" +
            "(<object)|" +
            "(<embed)|" +
            "(expression\\s*\\()"
    );

    // 危险字符模式
    private static final Pattern DANGEROUS_CHARS = Pattern.compile("[<>'\";\\\\`${}\\[\\]|]");

    // 最大输入长度
    private static final int MAX_QUERY_LENGTH = 1000;
    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_ID_LENGTH = 64;

    /**
     * 校验用户查询输入
     * 
     * @param query 用户查询
     * @return 安全处理后的查询
     */
    public static String validateQuery(String query) {
        if (query == null || query.isBlank()) {
            return "";
        }

        String trimmed = query.trim();

        // 长度检查
        if (trimmed.length() > MAX_QUERY_LENGTH) {
            throw new BusinessException(ResultCode.BAD_REQUEST, 
                    "查询内容过长，最大允许 " + MAX_QUERY_LENGTH + " 字符");
        }

        // 检测潜在的注入攻击
        if (containsSqlInjection(trimmed)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "查询包含非法字符");
        }

        if (containsXss(trimmed)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "查询包含非法字符");
        }

        return sanitize(trimmed);
    }

    /**
     * 校验名称输入
     */
    public static String validateName(String name) {
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "名称不能为空");
        }

        String trimmed = name.trim();

        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new BusinessException(ResultCode.BAD_REQUEST, 
                    "名称过长，最大允许 " + MAX_NAME_LENGTH + " 字符");
        }

        if (DANGEROUS_CHARS.matcher(trimmed).find()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "名称包含非法字符");
        }

        return trimmed;
    }

    /**
     * 校验 ID 输入
     */
    public static String validateId(String id) {
        if (id == null || id.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "ID 不能为空");
        }

        String trimmed = id.trim();

        if (trimmed.length() > MAX_ID_LENGTH) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "ID 格式无效");
        }

        // ID 只允许字母、数字、下划线和连字符
        if (!trimmed.matches("^[a-zA-Z0-9_-]+$")) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "ID 格式无效");
        }

        return trimmed;
    }

    /**
     * 校验整数输入
     */
    public static int validateInt(String value, int min, int max, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, fieldName + " 不能为空");
        }

        try {
            int intValue = Integer.parseInt(value.trim());
            if (intValue < min || intValue > max) {
                throw new BusinessException(ResultCode.BAD_REQUEST, 
                        fieldName + " 必须在 " + min + " 到 " + max + " 之间");
            }
            return intValue;
        } catch (NumberFormatException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST, fieldName + " 必须是有效的整数");
        }
    }

    /**
     * 校验非空字符串
     */
    public static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, fieldName + " 不能为空");
        }
        return value.trim();
    }

    /**
     * 检测 SQL 注入
     */
    public static boolean containsSqlInjection(String input) {
        if (input == null) {
            return false;
        }
        return SQL_INJECTION_PATTERN.matcher(input).find();
    }

    /**
     * 检测 XSS
     */
    public static boolean containsXss(String input) {
        if (input == null) {
            return false;
        }
        return XSS_PATTERN.matcher(input).find();
    }

    /**
     * 清理输入（移除危险字符）
     */
    public static String sanitize(String input) {
        if (input == null) {
            return null;
        }
        // 移除或替换危险字符
        return input
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")
                .replace(";", "")
                .replace("--", "");
    }

}
