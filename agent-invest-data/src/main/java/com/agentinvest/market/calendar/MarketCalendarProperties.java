package com.agentinvest.market.calendar;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * A 股交易日历缓存与刷新配置。
 */
@Data
@ConfigurationProperties(prefix = "app.market-calendar")
public class MarketCalendarProperties {

    private boolean enabled = true;
    private long cacheTtlDays = 400;
    private long unknownLogIntervalMinutes = 30;
}
