package com.agentinvest.vo.monitor;

import com.agentinvest.monitor.InfrastructureMonitorService;
import com.agentinvest.monitor.RuntimeMonitorService;
import com.agentinvest.common.monitor.RuntimeObservations;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record MonitorOverviewVO(String instanceId, String bootId, Instant startedAt, Instant serverTime,
        long intervalSeconds, List<ComponentVO> components, RuntimeVO runtime) {
    public MonitorOverviewVO {
        components = components == null ? null : List.copyOf(components);
    }

    public static MonitorOverviewVO from(InfrastructureMonitorService.Snapshot snapshot) {
        return from(snapshot, null);
    }
    public static MonitorOverviewVO from(InfrastructureMonitorService.Snapshot snapshot, RuntimeMonitorService.Snapshot runtime) {
        return new MonitorOverviewVO(snapshot.instanceId(), snapshot.bootId(), snapshot.startedAt(),
                snapshot.serverTime(), snapshot.intervalSeconds(), snapshot.components().stream()
                .map(c -> new ComponentVO(c.id(), c.label(), c.status(), c.code(), c.scope(), c.observedAt(),
                        c.expiresAt(), c.lastSuccessAt(), c.elapsedMs(), c.checking(), c.stale(), c.measurements()))
                .toList(), runtime == null ? null : RuntimeVO.from(runtime));
    }

    public record RuntimeVO(int windowMinutes, int minimumSamples, String tradingDay, Instant calendarFetchedAt, String expectedDailyDate,
            List<SignalVO> signals, List<ResourceVO> resources) {
        public RuntimeVO {
            signals = signals == null ? null : List.copyOf(signals);
            resources = resources == null ? null : List.copyOf(resources);
        }

        static RuntimeVO from(RuntimeMonitorService.Snapshot value) {
            return new RuntimeVO(value.windowMinutes(), value.minimumSamples(), value.tradingDay(), value.calendarFetchedAt(), value.expectedDailyDate(),
                    value.signals().stream().map(SignalVO::from).toList(), value.resources().stream()
                    .map(r -> new ResourceVO(r.observedAt(), r.measurements().stream()
                            .map(m -> new MeasurementVO(m.id(), m.label(), m.value(), m.unit())).toList())).toList());
        }
    }
    public record SignalVO(String id, String group, String label, String status, Instant observedAt,
            Instant lastSuccessAt, Map<RuntimeObservations.Outcome, Long> counts, Double successRate, Long p95UpperMs,
            long retries, long fallbacks, long active, Instant activeSince, QualityVO quality) {
        public SignalVO {
            counts = counts == null ? null : Map.copyOf(counts);
        }

        static SignalVO from(RuntimeObservations.Snapshot value) {
            var q = value.quality();
            return new SignalVO(value.id(), value.group(), value.label(), value.status(), value.observedAt(),
                    value.lastSuccessAt(), value.counts(), value.successRate(), value.p95UpperMs(), value.retries(),
                    value.fallbacks(), value.active(), value.activeSince(), q == null ? null : new QualityVO(q.observedAt(), q.dataDate(),
                            q.fetchedAt(), q.source(), q.period(), q.cacheTier(), q.priceBasis(), q.volumeUnit(), q.rows(), q.stale()));
        }
    }
    public record QualityVO(Instant observedAt, String dataDate, Instant fetchedAt, String source, String period, String cacheTier,
            String priceBasis, String volumeUnit, int rows, boolean stale) { }
    public record ResourceVO(Instant observedAt, List<MeasurementVO> measurements) {
        public ResourceVO {
            measurements = measurements == null ? null : List.copyOf(measurements);
        }
    }
    public record MeasurementVO(String id, String label, Double value, String unit) { }

    public record ComponentVO(String id, String label, String status, String code, String scope,
            Instant observedAt, Instant expiresAt, Instant lastSuccessAt, Long elapsedMs,
            boolean checking, boolean stale, Map<String, Long> measurements) {
        public ComponentVO {
            measurements = measurements == null ? null : Map.copyOf(measurements);
        }
    }
}
