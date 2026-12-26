package com.agentinvest.common.util;

import java.util.UUID;

/**
 * ID 生成工具类
 */
public class IdGenerator {

    private IdGenerator() {}

    /**
     * 生成 UUID（不带横线）
     */
    public static String uuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 生成会议ID（用于分析会话）
     */
    public static String meetingId() {
        return "mt_" + uuid();
    }

    /**
     * 生成 Ticket（用于 SSE 连接认证）
     */
    public static String ticket() {
        return "tk_" + uuid();
    }

    /**
     * 生成 Trace ID
     */
    public static String traceId() {
        return "tr_" + uuid();
    }
}
