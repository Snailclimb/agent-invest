package com.agentinvest.monitor;

import java.time.LocalDateTime;

public record ScheduledNotificationTaskOverview(
        String taskId,
        String taskName,
        String description,
        boolean enabled,
        String cronExpression,
        String timezone,
        String scheduleText,
        LocalDateTime nextRunAt,
        String readinessStatus,
        String readinessText,
        ScheduledNotificationLastEvent lastEvent) {
}
