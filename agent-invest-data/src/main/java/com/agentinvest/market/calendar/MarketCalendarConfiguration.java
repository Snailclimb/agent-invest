package com.agentinvest.market.calendar;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MarketCalendarProperties.class)
public class MarketCalendarConfiguration {
}
