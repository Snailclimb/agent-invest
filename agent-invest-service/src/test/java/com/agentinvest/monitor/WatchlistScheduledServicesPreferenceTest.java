package com.agentinvest.monitor;

import com.agentinvest.alert.AlertTriggerService;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.monitor.mapper.WatchlistDailyReportMapper;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.user.UserService;
import com.agentinvest.user.entity.User;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WatchlistScheduledServicesPreferenceTest {

    @Mock
    private UserService userService;

    @Mock
    private WatchlistMonitorSupport monitorSupport;

    @Mock
    private MarketDataService marketDataService;

    @Mock
    private NotificationDispatcher notificationDispatcher;

    @Mock
    private AlertTriggerService alertTriggerService;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private WatchlistDailyReportMapper dailyReportMapper;

    @Mock
    private ScheduledNotificationPreferenceService preferenceService;

    @Mock
    private TradingCalendarCacheService tradingCalendarCacheService;

    @Mock
    private WatchlistPreOpenRiskRetryQueue retryQueue;

    @Test
    @DisplayName("pre-open risk scan skips disabled users before Redis lock")
    void preOpenRiskScan_disabledUser_skipsBeforeLock() {
        User user = activeUser();
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(user));
        when(preferenceService.isEnabled(1L, ScheduledNotificationTask.WATCHLIST_RISK_SCAN)).thenReturn(false);
        WatchlistPreOpenRiskScanService service = new WatchlistPreOpenRiskScanService(
                userService,
                monitorSupport,
                marketDataService,
                notificationDispatcher,
                alertTriggerService,
                redisTemplate,
                preferenceService,
                Clock.fixed(Instant.parse("2026-12-18T01:05:00Z"), ZoneId.of("Asia/Shanghai")),
                tradingCalendarCacheService,
                retryQueue);

        service.scanPreOpenRisks();

        verify(redisTemplate, never()).opsForValue();
        verify(notificationDispatcher, never()).dispatchDetailed(any());
        verify(alertTriggerService, never()).recordMonitoringEvent(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("daily report skips disabled users before Redis lock")
    void dailyReport_disabledUser_skipsBeforeLock() {
        User user = activeUser();
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(user));
        when(preferenceService.isEnabled(1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT)).thenReturn(false);
        WatchlistDailyReportService service = new WatchlistDailyReportService(
                userService,
                monitorSupport,
                notificationDispatcher,
                alertTriggerService,
                redisTemplate,
                dailyReportMapper,
                preferenceService);

        service.sendDailyReports();

        verify(redisTemplate, never()).opsForValue();
        verify(notificationDispatcher, never()).dispatchDetailed(any());
        verify(alertTriggerService, never()).recordMonitoringEvent(any(), any(), any(), any(), any(), any(), any(), any());
    }

    private User activeUser() {
        User user = new User();
        user.setId(1L);
        user.setStatus("ACTIVE");
        return user;
    }
}
