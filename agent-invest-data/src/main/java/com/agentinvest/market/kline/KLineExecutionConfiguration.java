package com.agentinvest.market.kline;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KLineExecutionProperties.class)
public class KLineExecutionConfiguration {
    @Bean(name = "marketKLineExecutor", destroyMethod = "shutdownNow")
    public ThreadPoolExecutor marketKLineExecutor(KLineExecutionProperties properties, MeterRegistry registry) {
        properties.validate();
        var executor = new ThreadPoolExecutor(properties.getWorkers(), properties.getWorkers(),
                30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(properties.getQueueCapacity()),
                Thread.ofPlatform().daemon(true).name("market-kline-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
        registry.gauge("agentinvest.market.kline.executor.active", executor, ThreadPoolExecutor::getActiveCount);
        registry.gauge("agentinvest.market.kline.executor.queued", executor, pool -> pool.getQueue().size());
        return executor;
    }
    @Bean(destroyMethod = "close")
    public KLineAdmissionRetryExecutor marketKLineAdmissionRetryExecutor(
            @org.springframework.beans.factory.annotation.Qualifier("marketKLineExecutor") ThreadPoolExecutor executor,
            KLineExecutionProperties properties, MeterRegistry registry) {
        var scheduler = new java.util.concurrent.ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon(true).name("market-kline-retry-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return new KLineAdmissionRetryExecutor(executor, scheduler,
                properties.getWorkers() + properties.getQueueCapacity(), registry);
    }
}
