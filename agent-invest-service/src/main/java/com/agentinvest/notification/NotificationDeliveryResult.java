package com.agentinvest.notification;

public record NotificationDeliveryResult(
        String channelId,
        String status,
        int attempts,
        String errorMessage
) {
    public boolean success() {
        return DeliveryStatus.SENT.name().equals(status);
    }

    public static NotificationDeliveryResult sent(String channelId, int attempts) {
        return new NotificationDeliveryResult(channelId, DeliveryStatus.SENT.name(), attempts, null);
    }

    public static NotificationDeliveryResult failed(String channelId, int attempts, String errorMessage) {
        return new NotificationDeliveryResult(channelId, DeliveryStatus.FAILED.name(), attempts, errorMessage);
    }

    public static NotificationDeliveryResult skipped(String channelId, String reason) {
        return new NotificationDeliveryResult(channelId, DeliveryStatus.SKIPPED.name(), 0, reason);
    }
}
