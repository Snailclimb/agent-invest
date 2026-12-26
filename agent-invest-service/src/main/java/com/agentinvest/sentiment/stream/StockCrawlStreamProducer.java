package com.agentinvest.sentiment.stream;

import com.agentinvest.sentiment.SentimentDataConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 股票爬取任务的 Redis Stream 生产者
 * 用于发送股票添加事件到消息队列
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StockCrawlStreamProducer {

    private final StringRedisTemplate redisTemplate;
    private final SentimentDataConfig config;
    private final MeterRegistry meterRegistry;

    // 写入与精确裁剪同一条 Redis 命令，允许丢弃尚未消费的旧预热任务。
    private static final RedisScript<String> APPEND = new DefaultRedisScript<>(
            "return redis.call('XADD', KEYS[1], 'MAXLEN', '=', ARGV[1], '*', "
                    + "'stockCode', ARGV[2], 'stockName', ARGV[3], 'timestamp', ARGV[4])", String.class);

    /**
     * 发送股票爬取任务到 Redis Stream
     *
     * @param stockCode 股票代码
     * @param stockName 股票名称
     * @return 消息ID
     */
    public String sendCrawlTask(String stockCode, String stockName) {
        if (stockCode == null || stockCode.isBlank()) {
            log.warn("send_crawl_task_skipped reason=empty_stock_code");
            return null;
        }

        Map<String, String> messageBody = new HashMap<>();
        messageBody.put("stockCode", stockCode);
        messageBody.put("stockName", stockName != null ? stockName : stockCode);
        messageBody.put("timestamp", String.valueOf(System.currentTimeMillis()));

        try {
            String messageId = redisTemplate.execute(APPEND, List.of(config.getStreamKey()),
                    Long.toString(Math.max(1, config.getStreamMaxLength())), stockCode,
                    messageBody.get("stockName"), messageBody.get("timestamp"));
            if (messageId == null) throw new IllegalStateException("XADD returned no message id");
            meterRegistry.counter("agentinvest.sentiment.stream.publish", "outcome", "SENT").increment();
            log.info("crawl_task_sent stockCode={} stockName={} messageId={}", stockCode, stockName, messageId);
            return messageId;

        } catch (Exception e) {
            meterRegistry.counter("agentinvest.sentiment.stream.publish", "outcome", "FAILED").increment();
            log.error("send_crawl_task_failed stockCode={} message={}", stockCode, e.getMessage(), e);
            return null;
        }
    }

    /**
     * 批量发送股票爬取任务
     *
     * @param stockCodes 股票代码列表
     */
    public void sendCrawlTasksBatch(Map<String, String> stockCodes) {
        if (stockCodes == null || stockCodes.isEmpty()) {
            return;
        }

        for (Map.Entry<String, String> entry : stockCodes.entrySet()) {
            sendCrawlTask(entry.getKey(), entry.getValue());
        }
    }
}
