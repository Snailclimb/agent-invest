package com.agentinvest.notification.config;

import com.agentinvest.common.util.ThreadFactoryUtils;
import com.agentinvest.notification.channel.feishu.FeishuChannel;
import com.agentinvest.notification.channel.wecom.WeComChannel;
import com.agentinvest.security.OutboundHttpClientFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Slf4j
@Configuration
@EnableConfigurationProperties(NotificationProperties.class)
public class NotificationConfig {

    @Bean("notificationExecutor")
    public ThreadPoolExecutor notificationExecutor() {
        return new ThreadPoolExecutor(
                2,
                4,
                60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(100),
                ThreadFactoryUtils.create("notification"),
                (r, executor) -> log.warn("notification_executor_overloaded task_rejected")
        );
    }

    @Bean
    public RestClient restClient(OutboundHttpClientFactory httpClientFactory) {
        return httpClientFactory.restClient(Duration.ofSeconds(5), Duration.ofSeconds(10));
    }

    @Bean
    public FeishuChannel feishuChannel(RestClient restClient, NotificationProperties properties) {
        return new FeishuChannel(restClient, properties);
    }

    @Bean
    public WeComChannel weComChannel(RestClient restClient, NotificationProperties properties) {
        return new WeComChannel(restClient, properties);
    }
}
