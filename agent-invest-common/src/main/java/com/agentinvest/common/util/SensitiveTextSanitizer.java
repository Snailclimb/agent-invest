package com.agentinvest.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 对准备进入日志、快照或诊断接口的文本做凭据脱敏和有界截断。
 */
public final class SensitiveTextSanitizer {

    private static final String SENSITIVE_KEY =
            "(?:api[_-]?key|authorization|access[_-]?token|refresh[_-]?token|token|password|secret|cookie)";
    private static final Pattern QUOTED_CREDENTIAL = Pattern.compile(
            "(?i)([\\\"']?" + SENSITIVE_KEY + "[\\\"']?\\s*[:=]\\s*)([\\\"'])(.*?)(\\2)");
    private static final Pattern UNQUOTED_CREDENTIAL = Pattern.compile(
            "(?i)([\\\"']?" + SENSITIVE_KEY + "[\\\"']?\\s*[:=]\\s*)(?![\\\"'])([^\\s,;}]+)");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)\\bBearer\\s+[^\\s\\\",;}]+");
    private static final Pattern OPENAI_STYLE_KEY = Pattern.compile("\\bsk-[A-Za-z0-9_-]{8,}\\b");
    private static final Pattern URL_USER_INFO = Pattern.compile(
            "(?i)(https?://)([^/@\\s:]+):([^/@\\s]+)@");

    private SensitiveTextSanitizer() {
    }

    public static SanitizedText sanitize(String raw, int maxLength) {
        if (raw == null) {
            return new SanitizedText(null, false, null);
        }
        if (maxLength < 0) {
            throw new IllegalArgumentException("maxLength must not be negative");
        }

        String sanitized = URL_USER_INFO.matcher(raw).replaceAll("$1***:***@");
        sanitized = QUOTED_CREDENTIAL.matcher(sanitized).replaceAll("$1$2***$4");
        sanitized = UNQUOTED_CREDENTIAL.matcher(sanitized).replaceAll("$1***");
        sanitized = BEARER_TOKEN.matcher(sanitized).replaceAll("Bearer ***");
        sanitized = OPENAI_STYLE_KEY.matcher(sanitized).replaceAll("sk-***");

        String hash = sha256(sanitized);
        boolean truncated = sanitized.length() > maxLength;
        String preview = truncated ? sanitized.substring(0, maxLength) : sanitized;
        return new SanitizedText(preview, truncated, hash);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    public record SanitizedText(String text, boolean truncated, String sha256) {
    }
}
