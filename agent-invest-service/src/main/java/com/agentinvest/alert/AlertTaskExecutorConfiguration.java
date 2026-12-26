package com.agentinvest.alert;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/** Dedicated zero-backlog executors for periodic alert scans. */
@Configuration
public class AlertTaskExecutorConfiguration {

    @Bean(name = "priceAlertExecutor")
    public Executor priceAlertExecutor() {
        return newAlertExecutor("alert-price-");
    }

    @Bean(name = "technicalAlertExecutor")
    public Executor technicalAlertExecutor() {
        return newAlertExecutor("alert-technical-");
    }

    private ThreadPoolTaskExecutor newAlertExecutor(String threadNamePrefix) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
