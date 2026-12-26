package com.agentinvest.monitor;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Independent, bounded sampling. Reading a snapshot never performs IO. */
@Service
public class InfrastructureMonitorService implements AutoCloseable {
    private final List<ProbeState> states;
    private final ThreadPoolExecutor executor;
    private final Clock clock;
    private final LongSupplier nanoTime;
    private final Duration interval;
    private final Duration deadline;
    private final Duration ttl;
    private final boolean enabled;
    private final MeterRegistry registry;
    private final String instanceId;
    private final String bootId = UUID.randomUUID().toString();
    private final Instant startedAt;

    @org.springframework.beans.factory.annotation.Autowired
    public InfrastructureMonitorService(List<InfrastructureProbe> probes, MeterRegistry registry,
            @Value("${app.monitor.interval:30s}") Duration interval,
            @Value("${app.monitor.deadline:40s}") Duration deadline,
            @Value("${app.monitor.ttl:90s}") Duration ttl,
            @Value("${app.monitor.instance-id:local}") String instanceId,
            @Value("${app.monitor.enabled:true}") boolean enabled) {
        this(probes, registry, interval, deadline, ttl, instanceId, Clock.systemUTC(), System::nanoTime, enabled);
    }

    InfrastructureMonitorService(List<InfrastructureProbe> probes, MeterRegistry registry,
            Duration interval, Duration deadline, Duration ttl, String instanceId,
            Clock clock, LongSupplier nanoTime, boolean enabled) {
        if (interval.compareTo(Duration.ofSeconds(5)) < 0 || deadline.isNegative() || deadline.isZero()
                || ttl.compareTo(interval.plus(deadline)) < 0 || probes.isEmpty()) {
            throw new IllegalArgumentException("Invalid monitor intervals or probes");
        }
        this.clock = clock;
        this.nanoTime = nanoTime;
        this.interval = interval;
        this.deadline = deadline;
        this.ttl = ttl;
        this.enabled = enabled;
        this.registry = registry;
        this.instanceId = instanceId;
        this.startedAt = clock.instant();
        states = probes.stream().map(ProbeState::new).toList();
        executor = new ThreadPoolExecutor(probes.size(), probes.size(), 30, TimeUnit.SECONDS,
                new SynchronousQueue<>(), Thread.ofPlatform().daemon().name("infra-monitor-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Scheduled(fixedDelay = 1000, initialDelay = 1000)
    public void tick() {
        if (!enabled) return;
        for (ProbeState state : states) {
            synchronized (state) {
                if (state.running) {
                    if (!state.timedOut && nanoTime.getAsLong() - state.startNanos >= deadline.toNanos()) {
                        state.timedOut = true;
                        state.elapsedMs = deadline.toMillis();
                        state.result = new InfrastructureProbe.ProbeResult("DOWN", "TIMEOUT",
                                "检测超过预算，等待底层调用释放；不启动重复检测", Map.of());
                        state.observedAt = clock.instant();
                        record(state, "TIMEOUT");
                    }
                    continue;
                }
                if (state.nextAt != null && clock.instant().isBefore(state.nextAt)) continue;
                state.running = true;
                state.timedOut = false;
                state.startNanos = nanoTime.getAsLong();
                try {
                    executor.execute(() -> sample(state));
                } catch (java.util.concurrent.RejectedExecutionException exception) {
                    state.running = false;
                    state.nextAt = clock.instant().plus(interval);
                }
            }
        }
    }

    private void sample(ProbeState state) {
        InfrastructureProbe.ProbeResult result;
        try {
            result = state.probe.check();
        } catch (RuntimeException exception) {
            result = new InfrastructureProbe.ProbeResult("DOWN", "CHECK_FAILED", "只读检测失败", Map.of());
        }
        synchronized (state) {
            try {
                // Monotonic check also rejects late results if the scheduler itself was delayed.
                if (!state.timedOut) {
                    boolean late = nanoTime.getAsLong() - state.startNanos >= deadline.toNanos();
                    state.result = late ? new InfrastructureProbe.ProbeResult("DOWN", "TIMEOUT",
                            "检测超过预算，迟到结果未采纳", Map.of()) : result;
                    state.observedAt = clock.instant();
                    state.elapsedMs = TimeUnit.NANOSECONDS.toMillis(nanoTime.getAsLong() - state.startNanos);
                    if ("UP".equals(state.result.status())) state.lastSuccessAt = state.observedAt;
                    record(state, state.result.code());
                }
            } finally {
                state.running = false;
                state.nextAt = clock.instant().plus(interval);
            }
        }
    }

    private void record(ProbeState state, String outcome) {
        registry.counter("agentinvest.monitor.checks", "component", state.probe.id(), "outcome", outcome).increment();
    }

    public Snapshot snapshot() {
        Instant now = clock.instant();
        List<ComponentSnapshot> components = states.stream().map(state -> {
            synchronized (state) {
                Instant expiresAt = state.observedAt == null ? null : state.observedAt.plus(ttl);
                boolean stale = expiresAt != null && !now.isBefore(expiresAt);
                return new ComponentSnapshot(state.probe.id(), state.probe.label(),
                        state.result == null ? "UNKNOWN" : state.result.status(),
                        state.result == null ? (enabled ? "NOT_CHECKED" : "DISABLED") : state.result.code(),
                        state.result == null ? (enabled ? "等待首次检查" : "自动采样已关闭") : state.result.scope(),
                        state.observedAt, expiresAt, state.lastSuccessAt,
                        state.timedOut ? Long.valueOf(deadline.toMillis()) : state.elapsedMs,
                        state.running, stale, state.result == null ? Map.of() : state.result.measurements());
            }
        }).toList();
        return new Snapshot(instanceId, bootId, startedAt, now, interval.toSeconds(), components);
    }

    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }

    public record Snapshot(String instanceId, String bootId, Instant startedAt, Instant serverTime,
            long intervalSeconds, List<ComponentSnapshot> components) {
        public Snapshot {
            components = components == null ? null : List.copyOf(components);
        }
    }
    public record ComponentSnapshot(String id, String label, String status, String code, String scope,
            Instant observedAt, Instant expiresAt, Instant lastSuccessAt, Long elapsedMs,
            boolean checking, boolean stale, Map<String, Long> measurements) {
        public ComponentSnapshot {
            measurements = measurements == null ? null : Map.copyOf(measurements);
        }
    }

    private static final class ProbeState {
        private final InfrastructureProbe probe;
        private InfrastructureProbe.ProbeResult result;
        private Instant observedAt;
        private Instant lastSuccessAt;
        private Instant nextAt;
        private Long elapsedMs;
        private long startNanos;
        private boolean running;
        private boolean timedOut;
        private ProbeState(InfrastructureProbe probe) { this.probe = probe; }
    }
}
