package com.agentinvest.monitor;

import java.time.LocalDateTime;

public record ScheduledNotificationLastEvent(
        Long id,
        String title,
        Boolean delivered,
        LocalDateTime deliveredAt,
        LocalDateTime createdAt) {
}
