package com.agentinvest.sentiment.stream;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Redis Stream 消息监听容器配置
 */
@Slf4j
@Configuration
public class StockCrawlStreamConfig implements ApplicationListener<ContextClosedEvent> {

    private final AtomicBoolean contextClosing = new AtomicBoolean(false);

    @Bean(destroyMethod = "stop")
    public StreamMessageListenerContainer<String, MapRecord<String, String, String>> streamMessageListenerContainer(
            RedisConnectionFactory connectionFactory) {

        StreamMessageListenerContainer.StreamMessageListenerContainerOptions<String, MapRecord<String, String, String>> options =
                StreamMessageListenerContainer.StreamMessageListenerContainerOptions.builder()
                        // 轮询超时时间
                        .pollTimeout(Duration.ofSeconds(2))
                        // 每次拉取的消息数量
                        .batchSize(10)
                        // 使用虚拟线程执行消息处理
                        .executor(Executors.newVirtualThreadPerTaskExecutor())
                        .phase(Integer.MAX_VALUE)
                        .autoStartup(true)
                        .errorHandler(this::handleListenerError)
                        .build();

        StreamMessageListenerContainer<String, MapRecord<String, String, String>> container =
                StreamMessageListenerContainer.create(connectionFactory, options);

        return container;
    }

    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        contextClosing.set(true);
    }

    private void handleListenerError(Throwable error) {
        if (isConnectionClosed(error)) {
            if (!contextClosing.get()) {
                log.warn("stream_listener_connection_closed_unexpected message={}",
                        error.getMessage(), error);
                return;
            }
            log.debug("stream_listener_connection_closed contextClosing={} message={}",
                    contextClosing.get(), error.getMessage());
            return;
        }
        log.error("stream_listener_error message={}", error.getMessage(), error);
    }

    private boolean isConnectionClosed(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains("Connection closed")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
