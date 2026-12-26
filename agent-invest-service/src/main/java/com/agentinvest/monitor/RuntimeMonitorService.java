package com.agentinvest.monitor;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.TradingDayStatus;
import java.util.Set;
import java.util.HashSet;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Reads local observations only. No SQL, Redis or upstream request occurs on the API thread. */
@Service
public class RuntimeMonitorService {
    private final RuntimeObservations observations;
    private final MeterRegistry meters;
    private final TradingCalendarCacheService calendar;
    private final Set<String> sourceSignals = new HashSet<>();
    private final ArrayDeque<ResourceSample> history = new ArrayDeque<>();

    public RuntimeMonitorService(RuntimeObservations observations, MeterRegistry meters, TradingCalendarCacheService calendar, List<MarketDataSource> sources) {
        this.observations = observations; this.meters = meters; this.calendar = calendar;
        for (MarketDataSource source : sources) {
            if (source.supportsRealTimeQuotes()) sourceSignals.add(RuntimeObservations.source("quote", source.getName()).name());
            if (source.supportsKLinePeriod("day")) sourceSignals.add(RuntimeObservations.source("kline", source.getName()).name());
        }
        sourceSignals.addAll(Set.of("NEWS_EASTMONEY", "NEWS_CLS", "NEWS_BAIDU"));
    }

    @Scheduled(fixedDelay = 30000, initialDelay = 1000)
    public synchronized void sampleResources() {
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        List<Measurement> values = new ArrayList<>();
        values.add(new Measurement("heap.used", "堆内存使用", (double) heap.getUsed(), "bytes"));
        values.add(new Measurement("heap.max", "堆内存上限", heap.getMax() < 0 ? null : (double) heap.getMax(), "bytes"));
        values.add(new Measurement("threads.live", "JVM 活跃线程", (double) ManagementFactory.getThreadMXBean().getThreadCount(), "count"));
        values.add(gauge("process.cpu.usage", "进程 CPU", "ratio"));
        values.add(gauge("hikaricp.connections.active", "数据库连接使用中", "count"));
        values.add(gauge("hikaricp.connections.pending", "数据库连接等待", "count"));
        values.add(gauge("hikaricp.connections.max", "数据库连接上限", "count"));
        values.add(gauge("agentinvest.market.kline.executor.active", "K 线执行线程", "count"));
        values.add(gauge("agentinvest.market.kline.executor.queued", "K 线排队任务", "count"));
        values.add(gauge("agentinvest.analysis.capacity.running", "分析运行任务", "count"));
        values.add(gauge("agentinvest.analysis.capacity.queued", "分析排队任务", "count"));
        values.add(gauge("agentinvest.sentiment.stream.retained", "Stream 保留消息（非积压）", "count"));
        values.add(gauge("agentinvest.sentiment.stream.pending", "Stream 待确认", "count"));
        values.add(gauge("agentinvest.sentiment.stream.lag", "Stream 未投递", "count"));
        var stream = observations.snapshot().stream().filter(item -> item.id().equals("STREAM_SAMPLE")).findFirst().orElseThrow();
        if (stream.observedAt() == null || stream.observedAt().isBefore(Instant.now().minusSeconds(90))) {
            values.replaceAll(item -> item.id().startsWith("agentinvest.sentiment.stream.")
                    ? new Measurement(item.id(), item.label(), null, item.unit()) : item);
        }
        history.addLast(new ResourceSample(Instant.now(), List.copyOf(values)));
        while (history.size() > 31) history.removeFirst();
    }

    private Measurement gauge(String name, String label, String unit) {
        Double value = null;
        try {
            var gauge = meters.find(name).gauge();
            if (gauge != null) {
                double sampled = gauge.value();
                if (Double.isFinite(sampled)) value = sampled;
            }
        } catch (RuntimeException ignored) { /* unavailable metrics remain unknown */ }
        return new Measurement(name, label, value, unit);
    }

    public synchronized Snapshot snapshot() {
        var decision = calendar.resolveLocal(LocalDate.now(ZoneId.of("Asia/Shanghai")));
        return new Snapshot(observations.windowMinutes(), observations.minimumSamples(),
                decision.status().name(), decision.fetchedAt(), expectedDailyDate(), observations.snapshot().stream()
                        .filter(item -> !item.group().equals("source") || sourceSignals.contains(item.id())).toList(), List.copyOf(history));
    }
    private String expectedDailyDate() {
        var now = java.time.ZonedDateTime.now(ZoneId.of("Asia/Shanghai"));
        LocalDate date = now.toLocalTime().isBefore(java.time.LocalTime.of(15, 5)) ? now.toLocalDate().minusDays(1) : now.toLocalDate();
        for (int i = 0; i < 20; i++, date = date.minusDays(1)) {
            var decision = calendar.resolveLocal(date);
            if (decision.status() == TradingDayStatus.UNKNOWN) return null;
            if (decision.status() == TradingDayStatus.OPEN) return date.toString();
        }
        return null;
    }
    public record Snapshot(int windowMinutes, int minimumSamples, String tradingDay, Instant calendarFetchedAt, String expectedDailyDate,
            List<RuntimeObservations.Snapshot> signals, List<ResourceSample> resources) {
        public Snapshot {
            signals = signals == null ? null : List.copyOf(signals);
            resources = resources == null ? null : List.copyOf(resources);
        }
    }
    public record ResourceSample(Instant observedAt, List<Measurement> measurements) {
        public ResourceSample {
            measurements = measurements == null ? null : List.copyOf(measurements);
        }
    }
    public record Measurement(String id, String label, Double value, String unit) { }
}
