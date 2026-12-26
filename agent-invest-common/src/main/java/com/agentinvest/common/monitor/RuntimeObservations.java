package com.agentinvest.common.monitor;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Fixed cardinality, minute buckets; contains neither request payloads nor user identifiers. */
@Component
public class RuntimeObservations {
    public enum Signal {
        QUOTE("data", "报价查询"), KLINE_LOAD("data", "K 线共享抓取"), KLINE("data", "K 线查询"), NEWS("data", "资讯来源刷新"),
        QUOTE_SINA("source", "新浪 · 报价"), QUOTE_TENCENT("source", "腾讯 · 报价"),
        QUOTE_EASTMONEY("source", "东方财富 · 报价"), QUOTE_OTHER("source", "其他 · 报价"),
        KLINE_SINA("source", "新浪 · K 线"), KLINE_TENCENT("source", "腾讯 · K 线"),
        KLINE_EASTMONEY("source", "东方财富 · K 线"), KLINE_BAIDU("source", "百度 · K 线"),
        KLINE_OTHER("source", "其他 · K 线"), NEWS_EASTMONEY("source", "东方财富 · 资讯"),
        NEWS_CLS("source", "财联社 · 资讯"), NEWS_BAIDU("source", "百度 · 资讯"),
        NEWS_OTHER("source", "其他 · 资讯"),
        ALERT_PRICE("task", "价格预警扫描"), ALERT_TECHNICAL("task", "技术预警扫描"),
        VERIFICATION("task", "分析验证批次"), STREAM("task", "舆情预热消费"),
        STREAM_ACK("task", "Stream 确认"), STREAM_SAMPLE("task", "Stream 积压采样"),
        DAILY_REPORT("task", "自选股日报扫描"), PREOPEN("task", "盘前风险扫描"),
        CLEANUP("task", "未启动会话清理"), DELIVERY_RETRY("task", "通知补投扫描"), DELIVERY("task", "通知投递"),
        ANALYSIS("ai", "股票分析会话"), MODEL("ai", "股票分析模型调用"),
        NEWS_MODEL("ai", "资讯模型调用");
        public final String group;
        public final String label;
        Signal(String group, String label) { this.group = group; this.label = label; }
    }
    public enum Outcome { SUCCESS, EMPTY, PARTIAL, STALE, FAILED, TIMEOUT, RATE_LIMITED, REJECTED, CANCELLED, SKIPPED, INCOMPATIBLE, INVALID_DATA }
    private static final long[] LIMITS = {10, 50, 100, 250, 500, 1000, 2500, 5000, 10000, 30000, 60000, 120000, 300000, Long.MAX_VALUE};
    private final Map<Signal, State> states = new EnumMap<>(Signal.class);
    private final Clock clock;
    private final int windowMinutes;
    private final int minimumSamples;
    private final MeterRegistry metrics;

    @Autowired
    public RuntimeObservations(MeterRegistry metrics,
            @Value("${app.monitor.window-minutes:15}") int windowMinutes,
            @Value("${app.monitor.minimum-samples:20}") int minimumSamples) {
        this(metrics, windowMinutes, minimumSamples, Clock.systemUTC());
    }
    public RuntimeObservations(MeterRegistry metrics, int windowMinutes, int minimumSamples, Clock clock) {
        if (windowMinutes < 1 || windowMinutes > 60 || minimumSamples < 1 || minimumSamples > 10000)
            throw new IllegalArgumentException("Invalid monitor window or sample threshold");
        this.metrics = metrics; this.windowMinutes = windowMinutes; this.minimumSamples = minimumSamples; this.clock = clock;
        for (Signal signal : Signal.values()) states.put(signal, new State(windowMinutes));
    }
    public int windowMinutes() { return windowMinutes; }
    public int minimumSamples() { return minimumSamples; }

    public Ticket start(Signal signal) {
        State state = states.get(signal);
        synchronized (state) {
            if (state.active++ == 0) state.activeSince = clock.instant();
        }
        return new Ticket(signal, System.nanoTime());
    }
    public final class Ticket {
        private final Signal signal;
        private final long started;
        private final AtomicBoolean finished = new AtomicBoolean();
        private Ticket(Signal signal, long started) { this.signal = signal; this.started = started; }
        public void finish(Outcome outcome) {
            if (!finished.compareAndSet(false, true)) return;
            State state = states.get(signal);
            synchronized (state) {
                state.active--;
                if (state.active == 0) state.activeSince = null;
            }
            record(signal, outcome, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        }
    }
    public void record(Signal signal, Outcome outcome, long elapsedMs) {
        record(signal, outcome, elapsedMs, 0, null);
    }
    public void record(Signal signal, Outcome outcome, long elapsedMs, int retries, Quality quality) {
        record(signal, outcome, elapsedMs, retries, quality, false);
    }
    public void record(Signal signal, Outcome outcome, long elapsedMs, int retries, Quality quality, boolean fallback) {
        Instant now = clock.instant();
        State state = states.get(signal);
        synchronized (state) {
            long minute = Math.floorDiv(now.getEpochSecond(), 60);
            int index = Math.floorMod(minute, windowMinutes);
            Bucket bucket = state.buckets[index];
            if (bucket == null || bucket.minute != minute) state.buckets[index] = bucket = new Bucket(minute);
            bucket.counts[outcome.ordinal()]++;
            bucket.retries += Math.max(0, retries);
            if (fallback) bucket.fallbacks++;
            if (outcome == Outcome.SUCCESS || outcome == Outcome.EMPTY) {
                if (elapsedMs >= 0) {
                    int bin = 0;
                    while (elapsedMs > LIMITS[bin]) bin++;
                    bucket.histogram[bin]++;
                }
                state.lastSuccessAt = now;
            }
            state.observedAt = now; state.lastOutcome = outcome;
            if (quality != null) state.quality = quality;
        }
        // Telemetry must never turn a completed operation into a failure.
        try {
            metrics.counter("agentinvest.monitor.operations", "signal", signal.name(), "outcome", outcome.name()).increment();
            if (elapsedMs >= 0) metrics.timer("agentinvest.monitor.duration", "signal", signal.name(), "outcome", outcome.name())
                    .record(elapsedMs, TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) { /* local snapshot remains available */ }
    }
    public void quality(Signal signal, Quality quality) {
        State state = states.get(signal);
        synchronized (state) { state.quality = quality; }
    }
    public List<Snapshot> snapshot() {
        Instant now = clock.instant();
        long minute = Math.floorDiv(now.getEpochSecond(), 60);
        List<Snapshot> result = new ArrayList<>();
        states.forEach((signal, state) -> {
            synchronized (state) {
                long[] counts = new long[Outcome.values().length];
                long[] histogram = new long[LIMITS.length];
                long retries = 0, fallbacks = 0;
                for (Bucket bucket : state.buckets) {
                    if (bucket == null || bucket.minute <= minute - windowMinutes || bucket.minute > minute) continue;
                    for (int i = 0; i < counts.length; i++) counts[i] += bucket.counts[i];
                    for (int i = 0; i < histogram.length; i++) histogram[i] += bucket.histogram[i];
                    retries += bucket.retries;
                    fallbacks += bucket.fallbacks;
                }
                Map<Outcome, Long> totals = new EnumMap<>(Outcome.class);
                for (Outcome outcome : Outcome.values()) totals.put(outcome, counts[outcome.ordinal()]);
                long success = totals.get(Outcome.SUCCESS) + totals.get(Outcome.EMPTY);
                long attempts = success + totals.get(Outcome.PARTIAL) + totals.get(Outcome.STALE)
                        + totals.get(Outcome.FAILED) + totals.get(Outcome.TIMEOUT) + totals.get(Outcome.RATE_LIMITED) + totals.get(Outcome.INCOMPATIBLE) + totals.get(Outcome.INVALID_DATA);
                boolean expired = state.observedAt == null || !now.isBefore(state.observedAt.plusSeconds(windowMinutes * 60L));
                result.add(new Snapshot(signal.name(), signal.group, signal.label,
                        expired ? "UNKNOWN" : state.lastOutcome.name(), state.observedAt, state.lastSuccessAt,
                        Map.copyOf(totals), attempts == 0 ? null : success * 100.0 / attempts,
                        percentile(histogram), retries, fallbacks, state.active, state.activeSince, state.quality));
            }
        });
        return List.copyOf(result);
    }
    private Long percentile(long[] histogram) {
        long count = Arrays.stream(histogram).sum();
        if (count < minimumSamples) return null;
        long target = (long) Math.ceil(count * .95), seen = 0;
        for (int i = 0; i < histogram.length; i++) {
            seen += histogram[i];
            if (seen >= target) return LIMITS[i] == Long.MAX_VALUE ? null : LIMITS[i];
        }
        return null;
    }
    public static Signal source(String operation, String source) {
        String name = source == null ? "" : source.toLowerCase(Locale.ROOT);
        String provider = name.contains("eastmoney") ? "EASTMONEY" : name.contains("tencent") ? "TENCENT"
                : name.contains("sina") ? "SINA" : name.contains("baidu") ? "BAIDU" : name.contains("cls") ? "CLS" : "OTHER";
        try { return Signal.valueOf(operation.toUpperCase(Locale.ROOT) + "_" + provider); }
        catch (IllegalArgumentException ex) { return Signal.valueOf(operation.toUpperCase(Locale.ROOT) + "_OTHER"); }
    }
    public static Outcome failure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String type = cause.getClass().getSimpleName();
            if (type.contains("RateLimit")) return Outcome.RATE_LIMITED;
            if (type.equals("RequestBudgetExceededException")) return Outcome.REJECTED;
            if (type.contains("Timeout")) return Outcome.TIMEOUT;
            if (cause instanceof InterruptedException) return Outcome.CANCELLED;
        }
        return Outcome.FAILED;
    }
    public static Outcome outcome(String value) {
        return switch (value == null ? "" : value.toLowerCase(Locale.ROOT)) {
            case "fresh", "success", "completed", "acked" -> Outcome.SUCCESS;
            case "empty" -> Outcome.EMPTY;
            case "stale" -> Outcome.STALE;
            case "partial" -> Outcome.PARTIAL;
            case "timeout", "deadline_exceeded", "analysis_deadline_exceeded" -> Outcome.TIMEOUT;
            case "interrupted", "cancelled" -> Outcome.CANCELLED;
            case "rate_limited" -> Outcome.RATE_LIMITED;
            case "busy", "rejected", "executor_rejected", "budget_exhausted" -> Outcome.REJECTED;
            case "lease_unavailable", "not_pending", "expired", "invalid" -> Outcome.SKIPPED;
            case "incompatible_basis" -> Outcome.INCOMPATIBLE;
            case "invalid_data" -> Outcome.INVALID_DATA;
            default -> Outcome.FAILED;
        };
    }
    public record Quality(Instant observedAt, String dataDate, Instant fetchedAt, String source, String period, String cacheTier,
            String priceBasis, String volumeUnit, int rows, boolean stale) { }
    public record Snapshot(String id, String group, String label, String status, Instant observedAt,
            Instant lastSuccessAt, Map<Outcome, Long> counts, Double successRate, Long p95UpperMs,
            long retries, long fallbacks, long active, Instant activeSince, Quality quality) {
        public Snapshot {
            counts = counts == null ? null : Map.copyOf(counts);
        }
    }
    private static final class State {
        private final Bucket[] buckets;
        private Instant observedAt, lastSuccessAt, activeSince;
        private Outcome lastOutcome;
        private long active;
        private Quality quality;
        private State(int size) { buckets = new Bucket[size]; }
    }
    private static final class Bucket {
        private final long minute;
        private final long[] counts = new long[Outcome.values().length];
        private final long[] histogram = new long[LIMITS.length];
        private long retries, fallbacks;
        private Bucket(long minute) { this.minute = minute; }
    }
}
