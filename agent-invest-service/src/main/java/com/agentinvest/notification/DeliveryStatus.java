package com.agentinvest.notification;

import java.util.List;

/** 通知投递状态；与分析验证任务的状态无关。 */
public enum DeliveryStatus {
    SENT, NOT_SENT, FAILED, SKIPPED;

    public static DeliveryStatus resolve(boolean delivered, List<String> statuses) {
        if (delivered) return SENT;
        if (statuses == null || statuses.isEmpty()) return NOT_SENT;
        if (statuses.contains(FAILED.name())) return FAILED;
        if (statuses.stream().allMatch(SKIPPED.name()::equals)) return SKIPPED;
        return NOT_SENT;
    }
}
