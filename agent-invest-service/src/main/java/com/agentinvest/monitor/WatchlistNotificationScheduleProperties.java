package com.agentinvest.monitor;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "app.monitor")
public class WatchlistNotificationScheduleProperties {

    public static final String DEFAULT_RISK_SCAN_CRON = "0 5 9 * * MON-FRI";
    public static final String DEFAULT_DAILY_REPORT_CRON = "0 10 15 * * MON-FRI";
    public static final String DEFAULT_ZONE = "Asia/Shanghai";

    private String watchlistPreOpenRiskCron = DEFAULT_RISK_SCAN_CRON;
    private String watchlistDailyReportCron = DEFAULT_DAILY_REPORT_CRON;
    private String zone = DEFAULT_ZONE;

    public String cronFor(ScheduledNotificationTask task) {
        return switch (task) {
            case WATCHLIST_RISK_SCAN -> watchlistPreOpenRiskCron;
            case WATCHLIST_DAILY_REPORT -> watchlistDailyReportCron;
        };
    }
}
