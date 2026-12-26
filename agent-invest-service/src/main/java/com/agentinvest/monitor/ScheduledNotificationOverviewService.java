package com.agentinvest.monitor;

import com.agentinvest.alert.AlertEventService;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ScheduledNotificationOverviewService {

    private final ScheduledNotificationPreferenceService preferenceService;
    private final NotificationConfigPersistenceService configPersistenceService;
    private final List<NotificationChannel> channels;
    private final WatchlistMonitorSupport monitorSupport;
    private final AlertEventService alertEventService;
    private final WatchlistNotificationScheduleProperties scheduleProperties;
    private final Clock clock;

    public List<ScheduledNotificationTaskOverview> listOverviews(Long userId) {
        Map<ScheduledNotificationTask, Boolean> preferences = preferenceService.getPreferences(userId);
        NotificationProperties userProps = configPersistenceService.buildProperties(userId);
        boolean hasUsableChannel = hasUsableChannel(userProps);
        List<WatchlistStock> watchlistStocks = monitorSupport.loadUserWatchlistStocks(userId);
        int watchlistCount = watchlistStocks.size();
        return Arrays.stream(ScheduledNotificationTask.values())
                .map(task -> buildOverview(userId, task, preferences, userProps, hasUsableChannel, watchlistCount))
                .toList();
    }

    public ScheduledNotificationTaskOverview getOverview(Long userId, ScheduledNotificationTask task) {
        Map<ScheduledNotificationTask, Boolean> preferences = preferenceService.getPreferences(userId);
        NotificationProperties userProps = configPersistenceService.buildProperties(userId);
        boolean hasUsableChannel = hasUsableChannel(userProps);
        int watchlistCount = monitorSupport.loadUserWatchlistStocks(userId).size();
        return buildOverview(userId, task, preferences, userProps, hasUsableChannel, watchlistCount);
    }

    public ScheduledNotificationTaskOverview setEnabled(
            Long userId,
            ScheduledNotificationTask task,
            boolean enabled) {
        preferenceService.setEnabled(userId, task, enabled);
        return getOverview(userId, task);
    }

    private ScheduledNotificationTaskOverview buildOverview(
            Long userId,
            ScheduledNotificationTask task,
            Map<ScheduledNotificationTask, Boolean> preferences,
            NotificationProperties userProps,
            boolean hasUsableChannel,
            int watchlistCount) {
        boolean enabled = preferences.getOrDefault(task, true);
        ScheduledNotificationReadinessStatus readiness =
                resolveReadiness(enabled, userProps, hasUsableChannel, watchlistCount);
        String cronExpression = scheduleProperties.cronFor(task);
        LocalDateTime nextRunAt = readiness == ScheduledNotificationReadinessStatus.DISABLED
                ? null
                : computeNextRunAt(cronExpression);
        return new ScheduledNotificationTaskOverview(
                task.taskId(),
                task.taskName(),
                task.description(),
                enabled,
                cronExpression,
                scheduleProperties.getZone(),
                resolveScheduleText(task, cronExpression),
                nextRunAt,
                readiness.name(),
                readiness.text(),
                loadLastEvent(userId, task));
    }

    private ScheduledNotificationReadinessStatus resolveReadiness(
            boolean enabled,
            NotificationProperties userProps,
            boolean hasUsableChannel,
            int watchlistCount) {
        if (!enabled) {
            return ScheduledNotificationReadinessStatus.DISABLED;
        }
        if (userProps == null || !userProps.isEnabled()) {
            return ScheduledNotificationReadinessStatus.NO_NOTIFICATION_CONFIG;
        }
        if (!hasUsableChannel) {
            return ScheduledNotificationReadinessStatus.NO_CHANNEL;
        }
        if (watchlistCount <= 0) {
            return ScheduledNotificationReadinessStatus.NO_WATCHLIST;
        }
        return ScheduledNotificationReadinessStatus.READY;
    }

    private boolean hasUsableChannel(NotificationProperties userProps) {
        if (userProps == null || !userProps.isEnabled()) {
            return false;
        }
        return channels.stream().anyMatch(channel -> channel.isEnabled(userProps));
    }

    private LocalDateTime computeNextRunAt(String cronExpression) {
        ZoneId zoneId = ZoneId.of(scheduleProperties.getZone());
        ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), zoneId);
        ZonedDateTime next = CronExpression.parse(cronExpression).next(now);
        return next == null ? null : next.toLocalDateTime();
    }

    private String resolveScheduleText(ScheduledNotificationTask task, String cronExpression) {
        String defaultCron = switch (task) {
            case WATCHLIST_RISK_SCAN -> WatchlistNotificationScheduleProperties.DEFAULT_RISK_SCAN_CRON;
            case WATCHLIST_DAILY_REPORT -> WatchlistNotificationScheduleProperties.DEFAULT_DAILY_REPORT_CRON;
        };
        if (defaultCron.equals(cronExpression)) {
            return task.defaultScheduleText();
        }
        return "cron: " + cronExpression;
    }

    private ScheduledNotificationLastEvent loadLastEvent(Long userId, ScheduledNotificationTask task) {
        AlertEventEntity event = alertEventService.getOne(new LambdaQueryWrapper<AlertEventEntity>()
                .eq(AlertEventEntity::getUserId, userId)
                .eq(AlertEventEntity::getRuleType, task.ruleType())
                .orderByDesc(AlertEventEntity::getCreatedAt)
                .last("LIMIT 1"));
        if (event == null) {
            return null;
        }
        return new ScheduledNotificationLastEvent(
                event.getId(),
                event.getTitle(),
                event.getDelivered(),
                event.getDeliveredAt(),
                event.getCreatedAt());
    }
}
