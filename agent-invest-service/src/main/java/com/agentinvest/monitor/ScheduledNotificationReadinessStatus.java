package com.agentinvest.monitor;

public enum ScheduledNotificationReadinessStatus {
    DISABLED("已关闭，下次运行不会发送"),
    NO_NOTIFICATION_CONFIG("未配置通知，请先在全局设置中启用通知"),
    NO_CHANNEL("没有可用通知渠道，请配置飞书或企业微信 Webhook"),
    NO_WATCHLIST("暂无自选股，添加自选股后才会发送"),
    READY("已就绪，下次运行时发送");

    private final String text;

    ScheduledNotificationReadinessStatus(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }
}
