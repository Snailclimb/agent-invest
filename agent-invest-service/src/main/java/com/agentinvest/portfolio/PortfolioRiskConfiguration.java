package com.agentinvest.portfolio;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.core.task.AsyncTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/** 持仓风险数据加载的专用执行器。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PortfolioRiskProperties.class)
public class PortfolioRiskConfiguration {

    @Bean(name = "portfolioRiskExecutor")
    public AsyncTaskExecutor portfolioRiskExecutor(PortfolioRiskProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getMaxConcurrency());
        executor.setMaxPoolSize(properties.getMaxConcurrency());
        executor.setQueueCapacity(properties.getQueueCapacity());
        executor.setThreadNamePrefix("portfolio-risk-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
