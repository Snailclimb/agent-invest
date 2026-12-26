package com.agentinvest.analysis.verification;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;

import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.common.util.ThreadFactoryUtils;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import io.micrometer.core.instrument.MeterRegistry;

/** 以 Redis 租约协调定时与手工批次，失租后协作停止；结果写入另由数据库 CAS 保护。 */
@Slf4j
@Service
public class AnalysisVerificationRunCoordinator {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    static final String LEASE_KEY = "analysis:lease:verification-run";

    private final AnalysisVerificationService verificationService;
    private final RedisLeaseService leaseService;
    private final Duration leaseTtl;
    private final ScheduledExecutorService renewalScheduler;
    private final boolean ownsScheduler;
    private final MeterRegistry meterRegistry;

    @Autowired
    public AnalysisVerificationRunCoordinator(
            AnalysisVerificationService verificationService,
            RedisLeaseService leaseService,
            @Value("${app.analysis-verification.lease-minutes:30}") int leaseMinutes,
            MeterRegistry meterRegistry) {
        this(verificationService, leaseService,
                Duration.ofMinutes(Math.max(1, leaseMinutes)),
                Executors.newSingleThreadScheduledExecutor(
                        ThreadFactoryUtils.create("verification-lease-renewal")),
                true, meterRegistry);
    }

    AnalysisVerificationRunCoordinator(
            AnalysisVerificationService verificationService,
            RedisLeaseService leaseService,
            Duration leaseTtl,
            ScheduledExecutorService renewalScheduler,
            MeterRegistry meterRegistry) {
        this(verificationService, leaseService, leaseTtl, renewalScheduler, false, meterRegistry);
    }

    private AnalysisVerificationRunCoordinator(
            AnalysisVerificationService verificationService,
            RedisLeaseService leaseService,
            Duration leaseTtl,
            ScheduledExecutorService renewalScheduler,
            boolean ownsScheduler,
            MeterRegistry meterRegistry) {
        this.verificationService = verificationService;
        this.leaseService = leaseService;
        this.leaseTtl = leaseTtl;
        this.renewalScheduler = renewalScheduler;
        this.ownsScheduler = ownsScheduler;
        this.meterRegistry = meterRegistry;
    }

    /** Attempts one verification batch without waiting for another runner. */
    public RunResult run(int limit) {
        return run(control -> verificationService.verifyDueItems(limit, control));
    }

    public RunResult retrySession(Long userId, String sessionId) {
        return run(control -> verificationService.retrySession(userId, sessionId, control));
    }

    private RunResult run(Function<VerificationRunControl, AnalysisVerificationService.BatchResult> verify) {
        var observation = observations == null ? null : observations.start(Signal.VERIFICATION);
        Outcome status = Outcome.FAILED;
        try {
            RunResult result = runObserved(verify);
            status = switch (result.outcome()) {
                case COMPLETED -> Outcome.SUCCESS;
                case LEASE_UNAVAILABLE -> Outcome.SKIPPED;
                case LEASE_LOST -> Outcome.FAILED;
            };
            return result;
        } finally {
            if (observation != null) observation.finish(status);
        }
    }

    private RunResult runObserved(
            Function<VerificationRunControl, AnalysisVerificationService.BatchResult> verify) {
        Optional<RedisLeaseService.Lease> acquired = leaseService.tryAcquire(LEASE_KEY, leaseTtl);
        if (acquired.isEmpty()) {
            return recordResult(new RunResult(RunOutcome.LEASE_UNAVAILABLE, 0, 0));
        }
        try (RedisLeaseService.Lease lease = acquired.get()) {
            VerificationRunControl control = new VerificationRunControl();
            long renewalPeriodMs = Math.max(10L, leaseTtl.toMillis() / 3L);
            ScheduledFuture<?> renewal = renewalScheduler.scheduleWithFixedDelay(() -> {
                if (!control.isActive()) {
                    return;
                }
                try {
                    if (!lease.renew(leaseTtl)) {
                        control.invalidate();
                        log.error("verification_lease_renew_failed key={}", LEASE_KEY);
                    }
                } catch (RuntimeException ex) {
                    control.invalidate();
                    log.error("verification_lease_renew_error key={} error={}",
                            LEASE_KEY, ex.getMessage(), ex);
                }
            }, renewalPeriodMs, renewalPeriodMs, TimeUnit.MILLISECONDS);
            try {
                AnalysisVerificationService.BatchResult batch = verify.apply(control);
                return recordResult(new RunResult(control.isActive() ? RunOutcome.COMPLETED : RunOutcome.LEASE_LOST,
                        batch.processed(), batch.stale()));
            } catch (RuntimeException ex) {
                meterRegistry.counter("agentinvest.analysis.verification.runs", "outcome", "FAILED").increment();
                throw ex;
            } finally {
                control.invalidate();
                renewal.cancel(false);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        if (ownsScheduler) {
            renewalScheduler.shutdownNow();
        }
    }

    private RunResult recordResult(RunResult result) {
        meterRegistry.counter("agentinvest.analysis.verification.runs", "outcome", result.outcome().name()).increment();
        meterRegistry.counter("agentinvest.analysis.verification.stale_results").increment(result.stale());
        log.info("verification_run_finished outcome={} processed={} stale={}",
                result.outcome(), result.processed(), result.stale());
        return result;
    }

    public enum RunOutcome { COMPLETED, LEASE_UNAVAILABLE, LEASE_LOST }

    public record RunResult(RunOutcome outcome, int processed, int stale) {
        public boolean acquired() {
            return outcome != RunOutcome.LEASE_UNAVAILABLE;
        }
    }
}
