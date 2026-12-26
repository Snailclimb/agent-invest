package com.agentinvest.vo.notification;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
public class NotificationConfigVO {
    private boolean enabled;
    private String detailUrlTemplate;
    private FeishuVO feishu;
    private WeComVO wecom;
    private RetryVO retry;

    @Data
    @AllArgsConstructor
    public static class FeishuVO {
        private boolean enabled;
        private boolean webhookConfigured;
        private boolean secretConfigured;
    }

    @Data
    @AllArgsConstructor
    public static class WeComVO {
        private boolean enabled;
        private boolean webhookConfigured;
    }

    @Data
    @AllArgsConstructor
    public static class RetryVO {
        private int maxAttempts;
        private long backoffDelay;
        private double backoffMultiplier;
    }
}
