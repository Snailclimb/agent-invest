package com.agentinvest.market.sentiment;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;

class MarketSentimentConfigurationTest {

    @Test
    void configuresADedicatedSingleThreadScheduler() {
        ThreadPoolTaskScheduler scheduler = new MarketSentimentConfiguration()
                .marketSentimentTaskScheduler();

        assertThat(scheduler.getPoolSize()).isEqualTo(1);
        assertThat(scheduler.getThreadNamePrefix()).isEqualTo("market-sentiment-scheduler-");
    }

    @Test
    void refreshUsesTheDedicatedScheduler() throws NoSuchMethodException {
        Scheduled scheduled = MarketSentimentCacheService.class
                .getDeclaredMethod("refreshScheduled")
                .getAnnotation(Scheduled.class);

        assertThat(scheduled.scheduler()).isEqualTo("marketSentimentTaskScheduler");
    }
}
