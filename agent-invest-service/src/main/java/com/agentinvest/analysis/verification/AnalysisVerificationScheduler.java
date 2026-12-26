package com.agentinvest.analysis.verification;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.analysis-verification.enabled", havingValue = "true", matchIfMissing = true)
public class AnalysisVerificationScheduler {

    private final AnalysisVerificationService verificationService;
    private final AnalysisVerificationRunCoordinator runCoordinator;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    private final AtomicLong pendingBacklogGauge = new AtomicLong();
    private final AtomicLong failedBacklogGauge = new AtomicLong();
    private final AtomicLong overdueBacklogGauge = new AtomicLong();
    private final AtomicLong lastProcessedGauge = new AtomicLong();

    @PostConstruct
    public void registerMetrics() {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        if (registry == null) {
            return;
        }
        Gauge.builder("agentinvest.analysis.verification.backlog.pending",
                        pendingBacklogGauge, AtomicLong::get)
                .description("Pending analysis verification tasks")
                .register(registry);
        Gauge.builder("agentinvest.analysis.verification.backlog.failed",
                        failedBacklogGauge, AtomicLong::get)
                .description("Failed analysis verification tasks")
                .register(registry);
        Gauge.builder("agentinvest.analysis.verification.backlog.overdue",
                        overdueBacklogGauge, AtomicLong::get)
                .description("Overdue pending or failed analysis verification tasks")
                .register(registry);
        Gauge.builder("agentinvest.analysis.verification.last_processed",
                        lastProcessedGauge, AtomicLong::get)
                .description("Tasks processed by last analysis verification run")
                .register(registry);
    }

    @Scheduled(scheduler = "batchTaskScheduler", cron = "${app.analysis-verification.cron:0 30 18 * * MON-FRI}")
    public void verifyDueItems() {
        log.info("verification_scheduler_started");
        try {
            AnalysisVerificationRunCoordinator.RunResult result = runCoordinator.run(100);
            lastProcessedGauge.set(result.processed());
            updateBacklogMetrics();
            if (result.outcome() == AnalysisVerificationRunCoordinator.RunOutcome.LEASE_LOST) {
                log.warn("verification_scheduler_aborted reason=lease_lost processed={} stale={}",
                        result.processed(), result.stale());
            } else if (result.acquired()) {
                log.info("verification_scheduler_completed processed={} stale={}", result.processed(), result.stale());
            } else {
                log.info("verification_scheduler_skipped reason=lease_unavailable");
            }
        } catch (Exception e) {
            log.error("verification_scheduler_failed error={}", e.getMessage(), e);
            updateBacklogMetrics();
        }
    }

    private void updateBacklogMetrics() {
        try {
            AnalysisVerificationService.BacklogStats stats = verificationService.getBacklogStats();
            pendingBacklogGauge.set(stats.pendingCount());
            failedBacklogGauge.set(stats.failedCount());
            overdueBacklogGauge.set(stats.overdueCount());
            if (stats.overdueCount() > 0) {
                log.warn("verification_backlog_overdue stats={}", stats.toLogMap());
            } else {
                log.info("verification_backlog stats={}", stats.toLogMap());
            }
        } catch (RuntimeException ex) {
            log.warn("verification_backlog_stats_failed error={}", ex.getMessage(), ex);
        }
    }
}
