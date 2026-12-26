package com.agentinvest.notification.channel;

import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;

public interface NotificationChannel {

    String getChannelId();

    /**
     * 渠道是否启用（使用全局配置，兼容旧调用）
     */
    boolean isEnabled();

    /**
     * 使用指定配置判断渠道是否启用
     */
    boolean isEnabled(NotificationProperties props);

    NotificationResult send(NotificationEvent event, NotificationProperties properties);
}
