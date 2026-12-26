package com.agentinvest.sentiment.stream;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;
import static com.agentinvest.common.monitor.RuntimeObservations.outcome;

import com.agentinvest.sentiment.SentimentDataConfig;
import com.agentinvest.sentiment.SentimentDataService;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.Subscription;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import java.util.Map;

/**
 * 股票爬取任务的 Redis Stream 消费者
 * 监听 stream:stock:crawl 队列，触发舆情数据预爬取
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StockCrawlStreamConsumer implements StreamListener<String, MapRecord<String, String, String>> {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private final StringRedisTemplate redisTemplate;
    private final SentimentDataService sentimentDataService;
    private final SentimentDataConfig config;
    private final MeterRegistry meterRegistry;
    private final StreamMessageListenerContainer<String, MapRecord<String, String, String>> listenerContainer;

    private Subscription subscription;
    private String consumerName;

    @PostConstruct
    public void init() {
        try {
            // 生成唯一的消费者名称（主机名 + 时间戳）
            consumerName = InetAddress.getLocalHost().getHostName() + "-" + System.currentTimeMillis();
        } catch (Exception e) {
            consumerName = "consumer-" + System.currentTimeMillis();
        }

        String streamKey = config.getStreamKey();
        String groupName = config.getConsumerGroup();

        // 确保 Stream 和 Consumer Group 存在
        ensureStreamAndGroup(streamKey, groupName);

        try {
            redisTemplate.opsForStream().trim(streamKey, Math.max(1, config.getStreamMaxLength()));
        } catch (RuntimeException ex) {
            log.warn("stream_initial_trim_failed streamKey={} message={}", streamKey, ex.getMessage());
        }

        // 注册监听器
        subscription = listenerContainer.receive(
                Consumer.from(groupName, consumerName),
                StreamOffset.create(streamKey, ReadOffset.lastConsumed()),
                this
        );

        log.info("stream_consumer_started streamKey={} group={} consumer={}", streamKey, groupName, consumerName);
    }

    @PreDestroy
    public void destroy() {
        if (subscription != null) {
            subscription.cancel();
            log.info("stream_consumer_stopped consumer={}", consumerName);
        }
    }

    /**
     * 确保 Stream 和 Consumer Group 存在
     * Spring Data createGroup 使用 MKSTREAM，避免把初始化哨兵误计为业务消息。
     */
    private void ensureStreamAndGroup(String streamKey, String groupName) {
        try {
            redisTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0"), groupName);
            log.info("stream_group_created streamKey={} group={}", streamKey, groupName);
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().contains("BUSYGROUP")) {
                log.debug("stream_group_exists streamKey={} group={}", streamKey, groupName);
            } else {
                log.warn("stream_group_create_warning streamKey={} group={} message={}",
                        streamKey, groupName, e.getMessage());
            }
        }
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> value = message.getValue();
        String stockCode = value.get("stockCode");
        String stockName = value.get("stockName");
        String messageId = message.getId().getValue();

        meterRegistry.counter("agentinvest.sentiment.stream.received").increment();
        log.info("stream_message_received messageId={} stockCode={} stockName={}", messageId, stockCode, stockName);

        if (stockCode == null || stockCode.isBlank()) {
            outcome("INVALID");
            log.warn("stream_message_invalid messageId={} reason=missing_stock_code", messageId);
            acknowledgeMessage(message);
            return;
        }

        try {
            // 用 Redis 生成的 ID 计算排队年龄，不依赖生产者时钟或旧消息的 timestamp 字段。
            long enqueuedAt = Long.parseLong(messageId.substring(0, messageId.indexOf('-')));
            if (System.currentTimeMillis() - enqueuedAt > Math.max(1, config.getStreamTaskMaxAge().toMillis())) {
                outcome("EXPIRED");
                log.info("stream_prewarm_expired_dropped messageId={} stockCode={}", messageId, stockCode);
                return;
            }
            var result = sentimentDataService.prefetchData(stockCode);
            outcome(result.outcome().name());
            meterRegistry.counter("agentinvest.sentiment.prefetch.source", "source", "research", "outcome", result.research().name()).increment();
            meterRegistry.counter("agentinvest.sentiment.prefetch.source", "source", "guba", "outcome", result.guba().name()).increment();
            switch (result.outcome()) {
                case COMPLETED -> log.info("stream_prewarm_completed messageId={} stockCode={} research={} guba={}",
                        messageId, stockCode, result.research(), result.guba());
                case PARTIAL -> log.warn("stream_prewarm_partial_dropped messageId={} stockCode={} research={} guba={}",
                        messageId, stockCode, result.research(), result.guba());
                case FAILED -> log.warn("stream_prewarm_failed_dropped messageId={} stockCode={} research={} guba={}",
                        messageId, stockCode, result.research(), result.guba());
            }
        } catch (Exception e) {
            outcome("FAILED");
            log.error("stream_prewarm_exception_dropped messageId={} stockCode={} message={}",
                    messageId, stockCode, e.getMessage(), e);
        } finally {
            // ACK 仅表示最佳努力尝试结束，不表示抓取成功；不重试，也不删除消息正文。
            acknowledgeMessage(message);
        }
    }

    private void outcome(String outcome) {
        if (observations != null) observations.record(Signal.STREAM, RuntimeObservations.outcome(outcome), -1);
        meterRegistry.counter("agentinvest.sentiment.stream.attempt", "outcome", outcome).increment();
    }

    private void acknowledgeMessage(MapRecord<String, String, String> message) {
        try {
            Long acknowledged = redisTemplate.opsForStream().acknowledge(
                    config.getStreamKey(),
                    config.getConsumerGroup(),
                    message.getId()
            );
            if (observations != null && acknowledged != null) observations.record(Signal.STREAM_ACK,
                    acknowledged == 1 ? Outcome.SUCCESS : Outcome.SKIPPED, -1);
            if (acknowledged == null) throw new IllegalStateException("XACK returned no result");
            meterRegistry.counter("agentinvest.sentiment.stream.ack", "outcome",
                    acknowledged == 1 ? "ACKED" : "NOT_PENDING").increment();
        } catch (Exception e) {
            if (observations != null) observations.record(Signal.STREAM_ACK, Outcome.FAILED, -1);
            meterRegistry.counter("agentinvest.sentiment.stream.ack", "outcome", "FAILED").increment();
            log.warn("stream_message_ack_failed messageId={} message={}",
                    message.getId().getValue(), e.getMessage());
        }
    }
}
