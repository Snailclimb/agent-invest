package com.agentinvest.notification.event;

import java.time.LocalDateTime;

public record NotificationEvent(
        Long userId,
        String sessionId,
        String stockCode,
        String stockName,
        String sessionStatus,
        String summary,
        String userQuery,
        LocalDateTime completedAt
) {}
