package com.agentinvest.alert;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;
import static com.agentinvest.common.monitor.RuntimeObservations.outcome;

import com.agentinvest.common.util.ThreadFactoryUtils;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Coordinates alert scans so only one application instance polls market data per cycle. */
@Slf4j
@Service
public class AlertMonitorScheduler {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private static final String PRICE_LEASE_KEY = "market:lease:alert-price-scan";
    private static final String TECHNICAL_LEASE_KEY = "market:lease:alert-technical-scan";
    private static final Duration PRICE_LEASE_TTL = Duration.ofSeconds(30);
    private static final Duration TECHNICAL_LEASE_TTL = Duration.ofSeconds(120);

    private final AlertMonitorService monitorService;
    private final RedisLeaseService leaseService;
    private final Executor priceAlertExecutor;
    private final Executor technicalAlertExecutor;
    private final ScheduledExecutorService leaseRenewalScheduler;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    private MeterRegistry meterRegistry;

    public AlertMonitorScheduler(
            AlertMonitorService monitorService,
            RedisLeaseService leaseService,
            @Qualifier("priceAlertExecutor") Executor priceAlertExecutor,
            @Qualifier("technicalAlertExecutor") Executor technicalAlertExecutor,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.monitorService = monitorService;
        this.leaseService = leaseService;
        this.priceAlertExecutor = priceAlertExecutor;
        this.technicalAlertExecutor = technicalAlertExecutor;
        this.meterRegistryProvider = meterRegistryProvider;
        this.leaseRenewalScheduler = Executors.newSingleThreadScheduledExecutor(
                ThreadFactoryUtils.create("alert-lease-renewal"));
    }

    @PostConstruct
    public void registerMetrics() {
        meterRegistry = meterRegistryProvider.getIfAvailable();
    }

    @Scheduled(
            fixedRateString = "${app.alert.price-check-rate-ms:10000}",
            initialDelayString = "#{T(java.util.concurrent.ThreadLocalRandom).current().nextLong(0, 30001)}")
    public void schedulePriceScan() {
        submit(
                priceAlertExecutor,
                PRICE_LEASE_KEY,
                () -> runWithLease(
                        PRICE_LEASE_KEY, PRICE_LEASE_TTL, monitorService::checkPriceAlerts));
    }

    @Scheduled(
            fixedRateString = "${app.alert.technical-check-rate-ms:60000}",
            initialDelayString = "#{T(java.util.concurrent.ThreadLocalRandom).current().nextLong(0, 30001)}")
    public void scheduleTechnicalScan() {
        submit(
                technicalAlertExecutor,
                TECHNICAL_LEASE_KEY,
                () -> runWithLease(
                        TECHNICAL_LEASE_KEY,
                        TECHNICAL_LEASE_TTL,
                        monitorService::checkTechnicalAlerts));
    }

    private void submit(Executor executor, String key, Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException ex) {
            increment(key, "executor_rejected");
            log.info("alert_scan_skipped reason=executor_busy key={}", key);
        }
    }

    private void runWithLease(String key, Duration ttl, Runnable task) {
        var observation = observations == null ? null : observations.start(
                PRICE_LEASE_KEY.equals(key) ? Signal.ALERT_PRICE : Signal.ALERT_TECHNICAL);
        Outcome status = Outcome.FAILED;
        try {
            var acquired = leaseService.tryAcquire(key, ttl);
            if (acquired.isEmpty()) {
                status = Outcome.SKIPPED;
                increment(key, "lease_unavailable");
                return;
            }
            try (var lease = acquired.orElseThrow()) {
                AtomicBoolean renewalActive = new AtomicBoolean(true);
                long renewalPeriodMs = Math.max(10L, ttl.toMillis() / 3L);
                ScheduledFuture<?> renewal = leaseRenewalScheduler.scheduleWithFixedDelay(() -> {
                    if (!renewalActive.get()) return;
                    try {
                        if (!lease.renew(ttl)) {
                            renewalActive.set(false);
                            increment(key, "lease_renewal_failed");
                            log.error("alert_scan_lease_renew_failed key={}", key);
                        }
                    } catch (RuntimeException ex) {
                        renewalActive.set(false);
                        increment(key, "lease_renewal_failed");
                        log.error("alert_scan_lease_renew_error key={} errorType={}", key, ex.getClass().getSimpleName());
                    }
                }, renewalPeriodMs, renewalPeriodMs, TimeUnit.MILLISECONDS);
                try {
                    task.run();
                    status = renewalActive.get() ? Outcome.SUCCESS : Outcome.FAILED;
                    increment(key, "success");
                } finally {
                    renewalActive.set(false);
                    renewal.cancel(false);
                }
            }
        } catch (RuntimeException ex) {
            status = Outcome.FAILED;
            increment(key, "failure");
            log.error("alert_scan_failed key={} message={}", key, ex.getMessage(), ex);
        } finally {
            if (observation != null) observation.finish(status);
        }
    }

    private void increment(String key, String outcome) {
        if (observations != null && "executor_rejected".equals(outcome))
            observations.record(PRICE_LEASE_KEY.equals(key) ? Signal.ALERT_PRICE : Signal.ALERT_TECHNICAL, outcome(outcome), -1);
        if (meterRegistry == null) {
            return;
        }
        Counter.builder("agentinvest.alert.scan")
                .tag("scan", PRICE_LEASE_KEY.equals(key) ? "price" : "technical")
                .tag("outcome", outcome)
                .description("Alert market scan executions")
                .register(meterRegistry)
                .increment();
    }

    @PreDestroy
    public void shutdown() {
        leaseRenewalScheduler.shutdownNow();
    }
}
