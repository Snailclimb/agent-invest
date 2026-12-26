package com.agentinvest.market;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
public class SchedulingConfiguration {
    @Bean("taskScheduler")
    public ThreadPoolTaskScheduler taskScheduler() {
        return scheduler("periodic-", 3);
    }

    @Bean("batchTaskScheduler")
    public ThreadPoolTaskScheduler batchTaskScheduler() {
        return scheduler("batch-", 4);
    }

    private ThreadPoolTaskScheduler scheduler(String prefix, int poolSize) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix(prefix);
        scheduler.setPoolSize(poolSize);
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
