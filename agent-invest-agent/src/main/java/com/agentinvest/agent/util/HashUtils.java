package com.agentinvest.agent.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 哈希工具类
 * 使用 ThreadLocal 缓存 MessageDigest 实例以提高性能
 */
public final class HashUtils {

    private static final ThreadLocal<MessageDigest> SHA256_DIGEST = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    });

    private HashUtils() {
        // 工具类禁止实例化
    }

    /**
     * 计算 SHA-256 哈希值
     *
     * @param text 输入文本
     * @return 十六进制哈希字符串
     */
    public static String sha256(String text) {
        if (text == null) {
            return "";
        }
        MessageDigest digest = SHA256_DIGEST.get();
        digest.reset();
        byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }

    /**
     * 计算内容哈希（用于去重）
     *
     * @param source  数据来源
     * @param title   标题
     * @param url     URL
     * @return 哈希值
     */
    public static String contentHash(String source, String title, String url) {
        String combined = safeString(source) + "|" + safeString(title) + "|" + safeString(url);
        return sha256(combined);
    }

    /**
     * 安全获取字符串（null 转为空字符串）
     */
    private static String safeString(String value) {
        return value == null ? "" : value.trim();
    }
}
