package com.agentinvest.sentiment.stream;

import com.agentinvest.sentiment.SentimentDataConfig;
import com.agentinvest.sentiment.SentimentDataService;
import com.agentinvest.sentiment.model.SentimentPrefetchResult;
import com.agentinvest.sentiment.model.SentimentPrefetchResult.SourceStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Testcontainers
class StockCrawlStreamRedisTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static LettuceConnectionFactory factory;
    static StringRedisTemplate redis;
    private SentimentDataConfig config;
    private SimpleMeterRegistry metrics;
    private SentimentDataService data;
    private StockCrawlStreamProducer producer;
    private StockCrawlStreamConsumer consumer;
    private StockCrawlStreamMetrics monitor;

    @BeforeAll
    static void connect() {
        factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void disconnect() { factory.destroy(); }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        try (var connection = factory.getConnection()) { connection.serverCommands().flushDb(); }
        config = new SentimentDataConfig();
        metrics = new SimpleMeterRegistry();
        data = mock(SentimentDataService.class);
        producer = new StockCrawlStreamProducer(redis, config, metrics);
        consumer = new StockCrawlStreamConsumer(redis, data, config, metrics, mock(StreamMessageListenerContainer.class));
        monitor = new StockCrawlStreamMetrics(redis, config, metrics);
        monitor.register();
        // 验证 Spring Data createGroup 确实使用 MKSTREAM，不需要初始化哨兵。
        redis.opsForStream().createGroup(config.getStreamKey(), ReadOffset.from("0"), config.getConsumerGroup());
    }

    @Test
    void publishAtomicallyEnforcesExactBodyLimitAndAckDoesNotDeleteBody() {
        config.setStreamMaxLength(3);
        for (int i = 0; i < 8; i++) assertThat(producer.sendCrawlTask("600519", "test")).isNotNull();
        assertThat(redis.opsForStream().size(config.getStreamKey())).isEqualTo(3L);
        when(data.prefetchData("600519")).thenReturn(new SentimentPrefetchResult(SourceStatus.FETCHED, SourceStatus.FETCHED));
        var messages = read(10);
        assertThat(messages).hasSize(3);
        messages.forEach(consumer::onMessage);
        assertThat(redis.opsForStream().pending(config.getStreamKey(), config.getConsumerGroup()).getTotalPendingMessages()).isZero();
        assertThat(redis.opsForStream().size(config.getStreamKey())).isEqualTo(3L);
        assertThat(metrics.get("agentinvest.sentiment.stream.attempt").tag("outcome", "COMPLETED").counter().count()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"partial", "failed", "exception"})
    void unsuccessfulAttemptsAreAckedWithoutBeingReportedAsComplete(String mode) {
        if (mode.equals("exception")) when(data.prefetchData(anyString())).thenThrow(new IllegalStateException("fetch failed"));
        else when(data.prefetchData(anyString())).thenReturn(new SentimentPrefetchResult(
                mode.equals("partial") ? SourceStatus.CACHED : SourceStatus.FAILED, SourceStatus.FAILED));
        producer.sendCrawlTask("600519", "test");
        consumer.onMessage(read(1).getFirst());
        assertThat(redis.opsForStream().pending(config.getStreamKey(), config.getConsumerGroup()).getTotalPendingMessages()).isZero();
        assertThat(metrics.get("agentinvest.sentiment.stream.attempt").tag("outcome", mode.equals("partial") ? "PARTIAL" : "FAILED")
                .counter().count()).isEqualTo(1);
        assertThat(metrics.find("agentinvest.sentiment.stream.attempt").tag("outcome", "COMPLETED").counter()).isNull();
        assertThat(metrics.get("agentinvest.sentiment.stream.ack").tag("outcome", "ACKED").counter().count()).isEqualTo(1);
    }

    @Test
    void oldMessageIsDroppedByRedisIdEvenWhenPayloadClaimsNewTimestamp() {
        config.setStreamTaskMaxAge(Duration.ofMinutes(30));
        redis.opsForStream().add(StreamRecords.mapBacked(Map.of("stockCode", "600519", "timestamp", Long.toString(System.currentTimeMillis())))
                .withStreamKey(config.getStreamKey()).withId(RecordId.of((System.currentTimeMillis() - Duration.ofHours(1).toMillis()) + "-0")));
        consumer.onMessage(read(1).getFirst());
        verifyNoInteractions(data);
        assertThat(metrics.get("agentinvest.sentiment.stream.attempt").tag("outcome", "EXPIRED").counter().count()).isEqualTo(1);
        assertThat(redis.opsForStream().pending(config.getStreamKey(), config.getConsumerGroup()).getTotalPendingMessages()).isZero();
    }

    @Test
    void invalidMessageIsAckedAndDoesNotCallProviders() {
        redis.opsForStream().add(config.getStreamKey(), Map.of("unexpected", "payload"));
        consumer.onMessage(read(1).getFirst());
        verifyNoInteractions(data);
        assertThat(metrics.get("agentinvest.sentiment.stream.attempt").tag("outcome", "INVALID").counter().count()).isEqualTo(1);
        assertThat(redis.opsForStream().pending(config.getStreamKey(), config.getConsumerGroup()).getTotalPendingMessages()).isZero();
    }

    @Test
    void monitorDistinguishesUndeliveredLagFromPendingAndRetainedBodies() {
        producer.sendCrawlTask("600519", "test");
        producer.sendCrawlTask("600519", "test");
        var delivered = read(1).getFirst();
        monitor.refresh();
        assertThat(metrics.get("agentinvest.sentiment.stream.retained").gauge().value()).isEqualTo(2);
        assertThat(metrics.get("agentinvest.sentiment.stream.pending").gauge().value()).isEqualTo(1);
        assertThat(metrics.get("agentinvest.sentiment.stream.lag").gauge().value()).isEqualTo(1);
        redis.opsForStream().acknowledge(config.getStreamKey(), config.getConsumerGroup(), delivered.getId());
        monitor.refresh();
        assertThat(metrics.get("agentinvest.sentiment.stream.pending").gauge().value()).isZero();
        assertThat(metrics.get("agentinvest.sentiment.stream.retained").gauge().value()).isEqualTo(2);
    }

    @Test
    void trimmingDoesNotPretendToRecoverOrRemoveCrashedConsumersPendingEntries() {
        config.setStreamMaxLength(2);
        producer.sendCrawlTask("600519", "test");
        read(1); // 模拟消费者已领取后崩溃，未 ACK。
        for (int i = 0; i < 5; i++) producer.sendCrawlTask("600519", "test");
        monitor.refresh();
        assertThat(metrics.get("agentinvest.sentiment.stream.retained").gauge().value()).isEqualTo(2);
        assertThat(metrics.get("agentinvest.sentiment.stream.pending").gauge().value()).isEqualTo(1);
    }

    @Test
    void startupTrimsLegacyBacklogAndDoesNotPublishBootstrapMessage() {
        for (int i = 0; i < 8; i++) redis.opsForStream().add(config.getStreamKey(), Map.of("stockCode", "600519"));
        config.setStreamMaxLength(3);
        consumer.init();
        assertThat(redis.opsForStream().size(config.getStreamKey())).isEqualTo(3L);
        assertThat(read(10)).allSatisfy(message -> assertThat(message.getValue()).containsKey("stockCode"));
    }

    @Test
    void publishAndMetricsFailuresAreVisibleAndDoNotInventSuccessOrZeroBacklog() {
        redis.delete(config.getStreamKey());
        redis.opsForValue().set(config.getStreamKey(), "wrong type");
        assertThat(producer.sendCrawlTask("600519", "test")).isNull();
        assertThat(metrics.get("agentinvest.sentiment.stream.publish").tag("outcome", "FAILED").counter().count()).isEqualTo(1);
        monitor.refresh();
        assertThat(metrics.get("agentinvest.sentiment.stream.pending").gauge().value()).isNaN();
        assertThat(metrics.get("agentinvest.sentiment.stream.metrics_failures").counter().count()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ackFailureLeavesPendingVisibleWithoutPretendingFetchFailedOrRetrying() {
        producer.sendCrawlTask("600519", "test");
        var delivered = read(1).getFirst();
        when(data.prefetchData(anyString())).thenReturn(new SentimentPrefetchResult(SourceStatus.FETCHED, SourceStatus.FETCHED));
        var failingRedis = spy(redis);
        var operations = spy(redis.opsForStream());
        doReturn(operations).when(failingRedis).opsForStream();
        doThrow(new IllegalStateException("ack unavailable")).when(operations)
                .acknowledge(eq(config.getStreamKey()), eq(config.getConsumerGroup()), any(RecordId[].class));
        var failingConsumer = new StockCrawlStreamConsumer(failingRedis, data, config, metrics,
                mock(StreamMessageListenerContainer.class));
        failingConsumer.onMessage(delivered);
        monitor.refresh();
        assertThat(metrics.get("agentinvest.sentiment.stream.pending").gauge().value()).isEqualTo(1);
        assertThat(metrics.get("agentinvest.sentiment.stream.ack").tag("outcome", "FAILED").counter().count()).isEqualTo(1);
        assertThat(metrics.get("agentinvest.sentiment.stream.attempt").tag("outcome", "COMPLETED").counter().count()).isEqualTo(1);
        assertThat(read(10)).isEmpty(); // lastConsumed 只读新消息，没有自动 pending 接管。
        verify(data).prefetchData("600519");
    }

    private java.util.List<MapRecord<String, String, String>> read(int count) {
        return redis.<String, String>opsForStream().read(Consumer.from(config.getConsumerGroup(), "test-consumer"),
                StreamReadOptions.empty().count(count), StreamOffset.create(config.getStreamKey(), ReadOffset.lastConsumed()));
    }
}
