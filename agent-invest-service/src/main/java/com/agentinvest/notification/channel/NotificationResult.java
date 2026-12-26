package com.agentinvest.notification.channel;

public record NotificationResult(
        String channelId,
        boolean success,
        String errorMessage
) {
    public static NotificationResult ok(String channelId) {
        return new NotificationResult(channelId, true, null);
    }

    public static NotificationResult fail(String channelId, String errorMessage) {
        return new NotificationResult(channelId, false, errorMessage);
    }
}
