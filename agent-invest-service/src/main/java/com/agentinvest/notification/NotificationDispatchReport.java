package com.agentinvest.notification;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public record NotificationDispatchReport(List<NotificationDeliveryResult> deliveries) {

    public NotificationDispatchReport {
        deliveries = deliveries == null ? List.of() : List.copyOf(deliveries);
    }

    public boolean success() {
        return deliveries.stream().anyMatch(NotificationDeliveryResult::success) && !hasFailures();
    }

    public boolean hasFailures() {
        return deliveries.stream().anyMatch(delivery -> "FAILED".equals(delivery.status()));
    }

    public Set<String> failedChannelIds() {
        return deliveries.stream()
                .filter(delivery -> "FAILED".equals(delivery.status()))
                .map(NotificationDeliveryResult::channelId)
                .filter(channelId -> channelId != null && !channelId.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }
}
