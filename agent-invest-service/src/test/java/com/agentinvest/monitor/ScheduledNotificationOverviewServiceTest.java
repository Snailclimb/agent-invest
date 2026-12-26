package com.agentinvest.monitor;

import com.agentinvest.alert.AlertEventService;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.feishu.FeishuChannel;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduledNotificationOverviewServiceTest {

    @Mock
    private ScheduledNotificationPreferenceService preferenceService;

    @Mock
    private NotificationConfigPersistenceService configPersistenceService;

    @Mock
    private WatchlistMonitorSupport monitorSupport;

    @Mock
    private AlertEventService alertEventService;

    @Test
    @DisplayName("disabled has highest readiness priority and hides nextRunAt")
    void getOverview_disabled_hidesNextRunAt() {
        ScheduledNotificationOverviewService service = overviewService(List.of(), fixedClock(), defaultProperties());
        when(preferenceService.getPreferences(1L)).thenReturn(Map.of(
                ScheduledNotificationTask.WATCHLIST_RISK_SCAN, false,
                ScheduledNotificationTask.WATCHLIST_DAILY_REPORT, true));

        ScheduledNotificationTaskOverview overview = service.getOverview(
                1L, ScheduledNotificationTask.WATCHLIST_RISK_SCAN);

        assertThat(overview.readinessStatus()).isEqualTo("DISABLED");
        assertThat(overview.readinessText()).isEqualTo("已关闭，下次运行不会发送");
        assertThat(overview.nextRunAt()).isNull();
    }

    @Test
    @DisplayName("returns NO_NOTIFICATION_CONFIG when user notification config is absent")
    void getOverview_noConfig() {
        ScheduledNotificationOverviewService service = overviewService(List.of(), fixedClock(), defaultProperties());
        enabledPreferences();
        when(configPersistenceService.buildProperties(1L)).thenReturn(null);

        ScheduledNotificationTaskOverview overview = service.getOverview(
                1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT);

        assertThat(overview.readinessStatus()).isEqualTo("NO_NOTIFICATION_CONFIG");
    }

    @Test
    @DisplayName("uses channel.isEnabled(userProps) for NO_CHANNEL")
    void getOverview_feishuEnabledButWebhookBlank_noChannel() {
        NotificationProperties userProps = enabledNotificationProps();
        userProps.getFeishu().setEnabled(true);
        userProps.getFeishu().setWebhookUrl("");
        FeishuChannel feishuChannel = new FeishuChannel(mock(RestClient.class), new NotificationProperties());
        ScheduledNotificationOverviewService service = overviewService(
                List.of(feishuChannel), fixedClock(), defaultProperties());
        enabledPreferences();
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

        ScheduledNotificationTaskOverview overview = service.getOverview(
                1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT);

        assertThat(overview.readinessStatus()).isEqualTo("NO_CHANNEL");
    }

    @Test
    @DisplayName("returns NO_WATCHLIST after notification channel is ready")
    void getOverview_noWatchlist() {
        NotificationChannel channel = mock(NotificationChannel.class);
        NotificationProperties userProps = enabledNotificationProps();
        ScheduledNotificationOverviewService service = overviewService(List.of(channel), fixedClock(), defaultProperties());
        enabledPreferences();
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
        when(channel.isEnabled(userProps)).thenReturn(true);
        when(monitorSupport.loadUserWatchlistStocks(1L)).thenReturn(List.of());

        ScheduledNotificationTaskOverview overview = service.getOverview(
                1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT);

        assertThat(overview.readinessStatus()).isEqualTo("NO_WATCHLIST");
    }

    @Test
    @DisplayName("computes nextRunAt from fixed Clock and configured zone")
    void getOverview_ready_computesNextRunAtInConfiguredZone() {
        NotificationChannel channel = mock(NotificationChannel.class);
        NotificationProperties userProps = enabledNotificationProps();
        ScheduledNotificationOverviewService service = overviewService(List.of(channel), fixedClock(), defaultProperties());
        enabledPreferences();
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
        when(channel.isEnabled(userProps)).thenReturn(true);
        when(monitorSupport.loadUserWatchlistStocks(1L)).thenReturn(List.of(new WatchlistStock()));
        when(alertEventService.getOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        ScheduledNotificationTaskOverview overview = service.getOverview(
                1L, ScheduledNotificationTask.WATCHLIST_RISK_SCAN);

        assertThat(overview.readinessStatus()).isEqualTo("READY");
        assertThat(overview.nextRunAt()).isEqualTo(LocalDateTime.of(2026, 7, 9, 9, 5));
        assertThat(overview.cronExpression()).isEqualTo("0 5 9 * * MON-FRI");
        assertThat(overview.timezone()).isEqualTo("Asia/Shanghai");
        assertThat(overview.lastEvent()).isNull();
    }

    @Test
    @DisplayName("overview reads overridden cron and zone from properties")
    void getOverview_usesOverriddenCronAndZone() {
        WatchlistNotificationScheduleProperties properties = defaultProperties();
        properties.setWatchlistDailyReportCron("0 15 16 * * MON-FRI");
        properties.setZone("Asia/Tokyo");
        NotificationChannel channel = mock(NotificationChannel.class);
        NotificationProperties userProps = enabledNotificationProps();
        ScheduledNotificationOverviewService service = overviewService(List.of(channel), fixedClock(), properties);
        enabledPreferences();
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
        when(channel.isEnabled(userProps)).thenReturn(true);
        when(monitorSupport.loadUserWatchlistStocks(1L)).thenReturn(List.of(new WatchlistStock()));

        ScheduledNotificationTaskOverview overview = service.getOverview(
                1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT);

        assertThat(overview.cronExpression()).isEqualTo("0 15 16 * * MON-FRI");
        assertThat(overview.timezone()).isEqualTo("Asia/Tokyo");
        assertThat(overview.nextRunAt()).isEqualTo(LocalDateTime.of(2026, 7, 9, 16, 15));
    }

    @Test
    @DisplayName("returns last event when present")
    void getOverview_lastEvent() {
        NotificationChannel channel = mock(NotificationChannel.class);
        NotificationProperties userProps = enabledNotificationProps();
        AlertEventEntity event = new AlertEventEntity();
        event.setId(99L);
        event.setTitle("自选股收盘日报");
        event.setDelivered(true);
        event.setDeliveredAt(LocalDateTime.of(2026, 7, 8, 15, 10));
        event.setCreatedAt(LocalDateTime.of(2026, 7, 8, 15, 10));
        ScheduledNotificationOverviewService service = overviewService(List.of(channel), fixedClock(), defaultProperties());
        enabledPreferences();
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
        when(channel.isEnabled(userProps)).thenReturn(true);
        when(monitorSupport.loadUserWatchlistStocks(1L)).thenReturn(List.of(new WatchlistStock()));
        when(alertEventService.getOne(any(LambdaQueryWrapper.class))).thenReturn(event);

        ScheduledNotificationTaskOverview overview = service.getOverview(
                1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT);

        assertThat(overview.lastEvent()).isNotNull();
        assertThat(overview.lastEvent().id()).isEqualTo(99L);
        assertThat(overview.lastEvent().delivered()).isTrue();
    }

    private ScheduledNotificationOverviewService overviewService(
            List<NotificationChannel> channels,
            Clock clock,
            WatchlistNotificationScheduleProperties properties) {
        return new ScheduledNotificationOverviewService(
                preferenceService,
                configPersistenceService,
                channels,
                monitorSupport,
                alertEventService,
                properties,
                clock);
    }

    private void enabledPreferences() {
        when(preferenceService.getPreferences(1L)).thenReturn(Map.of(
                ScheduledNotificationTask.WATCHLIST_RISK_SCAN, true,
                ScheduledNotificationTask.WATCHLIST_DAILY_REPORT, true));
    }

    private Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-07-09T01:00:00Z"), ZoneOffset.UTC);
    }

    private WatchlistNotificationScheduleProperties defaultProperties() {
        return new WatchlistNotificationScheduleProperties();
    }

    private NotificationProperties enabledNotificationProps() {
        NotificationProperties props = new NotificationProperties();
        props.setEnabled(true);
        return props;
    }
}
