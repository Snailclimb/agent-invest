package com.agentinvest.market.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/** Isolates upstream market tasks in dedicated zero-backlog executors. */
@Configuration(proxyBeanMethods = false)
public class MarketBackgroundExecutorConfiguration {

    @Bean(name = "marketNewsExecutor")
    public Executor marketNewsExecutor() {
        return newExecutor("market-news-", 1);
    }

    @Bean(name = "marketSentimentExecutor")
    public Executor marketSentimentExecutor() {
        return newExecutor("market-sentiment-", 1);
    }

    @Bean(name = "marketLimitPoolExecutor")
    public Executor marketLimitPoolExecutor() {
        return newExecutor("market-limit-pools-", 1);
    }

    @Bean(name = "marketHealthExecutor")
    public Executor marketHealthExecutor() {
        return newExecutor("market-health-", 1);
    }

    @Bean(name = "marketQuoteExecutor")
    public Executor marketQuoteExecutor() {
        return newExecutor("market-quote-", 2);
    }

    private ThreadPoolTaskExecutor newExecutor(String threadNamePrefix, int poolSize) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(poolSize);
        executor.setMaxPoolSize(poolSize);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
