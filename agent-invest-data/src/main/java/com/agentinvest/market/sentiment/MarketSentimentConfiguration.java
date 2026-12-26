package com.agentinvest.market.sentiment;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.ZoneId;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MarketSentimentProperties.class)
public class MarketSentimentConfiguration {

    @Bean
    public MarketSentimentCalculator marketSentimentCalculator(MarketSentimentProperties properties) {
        return new MarketSentimentCalculator(properties, ZoneId.of("Asia/Shanghai"));
    }

    @Bean(name = "marketSentimentTaskScheduler")
    public ThreadPoolTaskScheduler marketSentimentTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("market-sentiment-scheduler-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(20);
        return scheduler;
    }
}
