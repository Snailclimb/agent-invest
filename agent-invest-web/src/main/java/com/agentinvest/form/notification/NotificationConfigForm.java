package com.agentinvest.form.notification;

import lombok.Data;

@Data
public class NotificationConfigForm {
    private Boolean enabled;
    private String detailUrlTemplate;
    private FeishuForm feishu;
    private WeComForm wecom;

    @Data
    public static class FeishuForm {
        private Boolean enabled;
        private String webhookUrl;
        private String secret;
    }

    @Data
    public static class WeComForm {
        private Boolean enabled;
        private String webhookUrl;
    }
}
