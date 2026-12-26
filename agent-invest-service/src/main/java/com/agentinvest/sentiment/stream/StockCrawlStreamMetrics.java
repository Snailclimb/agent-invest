package com.agentinvest.sentiment.stream;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;

import com.agentinvest.sentiment.SentimentDataConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Redis 只在后台采样，指标抓取不阻塞 Redis；未知状态用 NaN，不伪装成没有积压。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StockCrawlStreamMetrics {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private final StringRedisTemplate redis;
    private final SentimentDataConfig config;
    private final MeterRegistry registry;
    private volatile double retained = Double.NaN;
    private volatile double pending = Double.NaN;
    private volatile double lag = Double.NaN;

    @PostConstruct
    public void register() {
        Gauge.builder("agentinvest.sentiment.stream.retained", this, value -> value.retained).register(registry);
        Gauge.builder("agentinvest.sentiment.stream.pending", this, value -> value.pending).register(registry);
        Gauge.builder("agentinvest.sentiment.stream.lag", this, value -> value.lag).register(registry);
    }

    @Scheduled(fixedDelayString = "${app.sentiment.stream-metrics-interval-ms:30000}")
    public void refresh() {
        var observation = observations == null ? null : observations.start(Signal.STREAM_SAMPLE);
        Outcome status = Outcome.FAILED;
        try {
            Long size = redis.opsForStream().size(config.getStreamKey());
            retained = size == null ? Double.NaN : size.doubleValue();
            pending = Double.NaN;
            lag = Double.NaN;
            var groups = redis.opsForStream().groups(config.getStreamKey());
            for (var group : groups) {
                if (config.getConsumerGroup().equals(group.groupName())) {
                    pending = group.pendingCount();
                    Object rawLag = group.getRaw().get("lag");
                    if (rawLag instanceof Number number) lag = number.doubleValue();
                    break;
                }
            }
            status = Double.isFinite(pending) ? Outcome.SUCCESS : Outcome.PARTIAL;
        } catch (RuntimeException ex) {
            retained = pending = lag = Double.NaN;
            registry.counter("agentinvest.sentiment.stream.metrics_failures").increment();
            log.warn("stream_metrics_failed message={}", ex.getMessage());
        } finally {
            if (observation != null) observation.finish(status);
        }
    }
}
