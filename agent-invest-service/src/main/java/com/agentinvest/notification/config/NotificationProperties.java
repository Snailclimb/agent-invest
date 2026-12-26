package com.agentinvest.notification.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "app.notification")
public class NotificationProperties {

    private boolean enabled = false;
    private FeishuProperties feishu = new FeishuProperties();
    private WeComProperties wecom = new WeComProperties();
    private RetryProperties retry = new RetryProperties();
    private AlertRecoveryProperties alertRecovery = new AlertRecoveryProperties();
    private String detailUrlTemplate = "";

    @Data
    public static class FeishuProperties {
        private boolean enabled = false;
        private String webhookUrl = "";
        private String secret = "";
    }

    @Data
    public static class WeComProperties {
        private boolean enabled = false;
        private String webhookUrl = "";
    }

    @Data
    public static class RetryProperties {
        private int maxAttempts = 3;
        private long backoffDelay = 1000;
        private double backoffMultiplier = 2.0;
    }

    @Data
    public static class AlertRecoveryProperties {
        private boolean enabled = true;
        private int maxAttempts = 3;
        private long initialDelayMs = 60_000;
        private double backoffMultiplier = 2.0;
        private long maxDelayMs = 900_000;
        private long leaseDurationMs = 300_000;
        private int batchSize = 50;
    }
}
