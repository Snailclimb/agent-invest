package com.agentinvest.market.health;

import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.agentinvest.market.infrastructure.ProviderBudget;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockQuote;
import com.stock.crawler.model.TradingDayStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 数据源健康检查服务，按报价和 K 线周期隔离健康状态。
 */
@Slf4j
@Service
public class DataSourceHealthService {

    private static final String HEALTH_CHECK_STOCK_CODE = "sh000001";
    private static final String HEALTH_CHECK_KLINE_STOCK_CODE = "sh600519";
    private static final Set<String> PASSIVE_HEALTH_CHECK_SOURCES =
            Set.of("BaiduKLine", "EastMoney", "EastMoneyIndex");
    private static final int HEALTH_CHECK_KLINE_DAYS = 5;
    private static final int HEALTH_CHECK_TIMEOUT_SECONDS = 5;
    private static final int FAILURE_THRESHOLD = 3;
    private static final long COOLDOWN_DURATION_SECONDS = 60;
    private static final int SLOW_RESPONSE_THRESHOLD_MS = 5000;
    private static final String HEALTH_LEASE_KEY = "lease:market:health:probe";
    private static final Duration HEALTH_LEASE_TTL = Duration.ofSeconds(50);
    private static final Duration TRADING_HEALTH_INTERVAL = Duration.ofMinutes(1);
    private static final Duration OFF_HOURS_HEALTH_INTERVAL = Duration.ofMinutes(5);
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final List<MarketDataSource> dataSources;
    private final Map<HealthKey, DataSourceHealth> healthMap = new ConcurrentHashMap<>();
    private final Map<HealthKey, Instant> lastRealActivity = new ConcurrentHashMap<>();
    private final ExecutorService healthCheckExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final RedisLeaseService leaseService;
    private final RedisTokenBucketService tokenBucketService;
    private final RedisProviderConcurrencyService concurrencyService;
    private final Clock clock;
    private final TradingCalendarCacheService tradingCalendarCacheService;
    private final AtomicReference<Instant> lastScheduledProbe = new AtomicReference<>();
    private Executor schedulingExecutor = Runnable::run;

    @Autowired
    void setSchedulingExecutor(@Qualifier("marketHealthExecutor") Executor schedulingExecutor) {
        this.schedulingExecutor = schedulingExecutor;
    }

    @Autowired
    public DataSourceHealthService(
            List<MarketDataSource> dataSources,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService,
            RedisProviderConcurrencyService concurrencyService,
            Clock clock,
            TradingCalendarCacheService tradingCalendarCacheService) {
        this.dataSources = dataSources.stream()
                .sorted(Comparator.comparingInt(MarketDataSource::getPriority))
                .toList();
        for (MarketDataSource dataSource : dataSources) {
            initializeCapabilities(dataSource);
        }
        this.leaseService = leaseService;
        this.tokenBucketService = tokenBucketService;
        this.concurrencyService = concurrencyService;
        this.clock = clock;
        this.tradingCalendarCacheService = tradingCalendarCacheService;
        log.info("datasource_health_service_initialized count={}", dataSources.size());
    }

    public DataSourceHealthService(List<MarketDataSource> dataSources) {
        this(dataSources, null, null, null, Clock.system(MARKET_ZONE), null);
    }

    public DataSourceHealthService(
            List<MarketDataSource> dataSources,
            RedisLeaseService leaseService,
            RedisTokenBucketService tokenBucketService) {
        this(dataSources, leaseService, tokenBucketService, null, Clock.system(MARKET_ZONE), null);
    }

    /**
     * 定时只探测报价与日 K；周、月、年健康状态由真实请求更新。
     */
    @Scheduled(scheduler = "batchTaskScheduler",
            fixedDelay = 60000,
            initialDelayString = "#{T(java.util.concurrent.ThreadLocalRandom).current().nextLong(0, 30001)}")
    public void performHealthCheck() {
        try {
            schedulingExecutor.execute(() -> {
                if (shouldRunHealthCheck(Instant.now(clock))) {
                    performHealthCheckNow();
                }
            });
        } catch (RejectedExecutionException ex) {
            log.info("datasource_health_probe_skipped reason=executor_busy");
        }
    }

    void performHealthCheckNow() {
        if (leaseService == null) {
            performHealthCheckInternal();
            return;
        }
        var lease = leaseService.tryAcquire(HEALTH_LEASE_KEY, HEALTH_LEASE_TTL);
        if (lease.isEmpty()) {
            return;
        }
        try (RedisLeaseService.Lease _ = lease.orElseThrow()) {
            performHealthCheckInternal();
        }
    }

    boolean shouldRunHealthCheck(Instant now) {
        Duration interval = healthInterval(now);
        while (true) {
            Instant previous = lastScheduledProbe.get();
            if (previous != null && now.isBefore(previous.plus(interval))) {
                return false;
            }
            if (lastScheduledProbe.compareAndSet(previous, now)) {
                return true;
            }
        }
    }

    private void performHealthCheckInternal() {
        for (MarketDataSource dataSource : dataSources) {
            if (PASSIVE_HEALTH_CHECK_SOURCES.contains(dataSource.getName())) {
                continue;
            }
            if (dataSource.supportsRealTimeQuotes()) {
                if (!hasRecentRealActivity(dataSource.getName(), Capability.QUOTE)
                        && tryProviderCall(dataSource, () -> checkQuoteSource(dataSource))) {
                    log.debug("datasource_quote_health_probe_completed source={}", dataSource.getName());
                }
            }
            if (dataSource.supportsKLinePeriod("day")) {
                if (!hasRecentRealActivity(dataSource.getName(), Capability.KLINE_DAY)
                        && tryProviderCall(dataSource, () -> checkDailyKLineSource(dataSource))) {
                    log.debug("datasource_kline_health_probe_completed source={}", dataSource.getName());
                }
            }
        }
    }

    private boolean hasRecentRealActivity(String sourceName, Capability capability) {
        Instant now = Instant.now(clock);
        Instant lastActivity = lastRealActivity.get(new HealthKey(sourceName, capability));
        return lastActivity != null && now.isBefore(lastActivity.plus(healthInterval(now)));
    }

    private Duration healthInterval(Instant instant) {
        return isTradingSession(instant)
                ? TRADING_HEALTH_INTERVAL
                : OFF_HOURS_HEALTH_INTERVAL;
    }

    private boolean isTradingSession(Instant instant) {
        var marketTime = instant.atZone(MARKET_ZONE);
        DayOfWeek dayOfWeek = marketTime.getDayOfWeek();
        if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
            return false;
        }
        if (tradingCalendarCacheService != null) {
            var decision = tradingCalendarCacheService.resolveLocal(marketTime.toLocalDate());
            if (decision != null && decision.status() == TradingDayStatus.CLOSED) {
                return false;
            }
        }
        LocalTime time = marketTime.toLocalTime();
        boolean morning = !time.isBefore(LocalTime.of(9, 30))
                && !time.isAfter(LocalTime.of(11, 30));
        boolean afternoon = !time.isBefore(LocalTime.of(13, 0))
                && !time.isAfter(LocalTime.of(15, 5));
        return morning || afternoon;
    }

    private boolean tryProviderCall(MarketDataSource dataSource, Runnable action) {
        ProviderBudget budget = budgetFor(dataSource.getName());
        RedisProviderConcurrencyService.Permit permit = null;
        if (concurrencyService != null) {
            var acquired = concurrencyService.tryAcquire(
                    budget.provider(), providerConcurrency(budget.provider()), Duration.ofSeconds(7));
            if (acquired.isEmpty()) {
                return false;
            }
            permit = acquired.orElseThrow();
        }
        try (RedisProviderConcurrencyService.Permit _ = permit) {
            if (tokenBucketService != null && !tokenBucketService.tryAcquire(
                    budget.provider(), budget.refillPeriod(), budget.burst())) {
                return false;
            }
            action.run();
            return true;
        }
    }

    private int providerConcurrency(String provider) {
        return "tencent".equals(provider) ? 2 : 1;
    }

    private ProviderBudget budgetFor(String sourceName) {
        return ProviderBudget.forSource(sourceName);
    }

    public List<MarketDataSource> getAvailableQuoteSources() {
        return getAvailableSources(Capability.QUOTE, MarketDataSource::supportsRealTimeQuotes);
    }

    public List<MarketDataSource> getAvailableKLineSources(String period) {
        Capability capability = Capability.fromPeriod(period);
        return getAvailableSources(capability, source -> source.supportsKLinePeriod("day"));
    }

    public void markQuoteSuccess(String sourceName, long latencyMs) {
        lastRealActivity.put(new HealthKey(sourceName, Capability.QUOTE), Instant.now(clock));
        healthFor(sourceName, Capability.QUOTE).recordSuccess(latencyMs);
    }

    public void markQuoteFailure(String sourceName, String reason) {
        lastRealActivity.put(new HealthKey(sourceName, Capability.QUOTE), Instant.now(clock));
        healthFor(sourceName, Capability.QUOTE).recordFailure(reason);
    }

    public void markKLineSuccess(String sourceName, String period, long latencyMs) {
        Capability capability = Capability.fromPeriod(period);
        lastRealActivity.put(new HealthKey(sourceName, capability), Instant.now(clock));
        healthFor(sourceName, capability).recordSuccess(latencyMs);
    }

    public void markKLineFailure(String sourceName, String period, String reason) {
        Capability capability = Capability.fromPeriod(period);
        lastRealActivity.put(new HealthKey(sourceName, capability), Instant.now(clock));
        healthFor(sourceName, capability).recordFailure(reason);
    }

    public DataSourceHealthStatus getHealthStatus(String sourceName) {
        List<DataSourceHealth> states = healthMap.entrySet().stream()
                .filter(entry -> entry.getKey().sourceName().equals(sourceName))
                .map(Map.Entry::getValue)
                .toList();
        if (states.isEmpty()) {
            return new DataSourceHealthStatus(sourceName, "UNKNOWN", 0, 0, 0, 0, null);
        }

        int unhealthyCount = (int) states.stream().filter(state -> !state.isHealthy()).count();
        String status = unhealthyCount == states.size()
                ? "UNHEALTHY"
                : unhealthyCount > 0 ? "DEGRADED" : "HEALTHY";
        int successCount = states.stream().mapToInt(state -> state.successCount.get()).sum();
        int failureCount = states.stream().mapToInt(state -> state.failureCount.get()).sum();
        int consecutiveFailures = states.stream()
                .mapToInt(state -> state.consecutiveFailures.get())
                .max()
                .orElse(0);
        long totalLatency = states.stream().mapToLong(state -> state.totalLatency.get()).sum();
        long averageLatency = successCount == 0 ? 0 : totalLatency / successCount;
        String lastError = states.stream()
                .map(state -> state.lastError)
                .filter(error -> error != null && !error.isBlank())
                .findFirst()
                .orElse(null);
        return new DataSourceHealthStatus(
                sourceName,
                status,
                successCount,
                failureCount,
                consecutiveFailures,
                averageLatency,
                lastError);
    }

    public List<DataSourceHealthStatus> getAllHealthStatus() {
        return dataSources.stream()
                .map(MarketDataSource::getName)
                .distinct()
                .map(this::getHealthStatus)
                .toList();
    }

    private List<MarketDataSource> getAvailableSources(
            Capability capability,
            java.util.function.Predicate<MarketDataSource> capabilityFilter) {
        return dataSources.stream()
                .filter(MarketDataSource::isAvailable)
                .filter(capabilityFilter)
                .filter(source -> healthFor(source.getName(), capability).isHealthy())
                .sorted(Comparator.comparingInt(MarketDataSource::getPriority)
                        .thenComparingLong(source -> healthFor(source.getName(), capability).getAverageLatency()))
                .toList();
    }

    private void initializeCapabilities(MarketDataSource dataSource) {
        if (dataSource.supportsRealTimeQuotes()) {
            healthFor(dataSource.getName(), Capability.QUOTE);
        }
        if (dataSource.supportsKLinePeriod("day")) {
            for (Capability capability : Capability.KLINE_CAPABILITIES) {
                healthFor(dataSource.getName(), capability);
            }
        }
    }

    private void checkQuoteSource(MarketDataSource dataSource) {
        long startTime = System.currentTimeMillis();
        Future<List<StockQuote>> request = healthCheckExecutor.submit(
                () -> dataSource.getRealTimeQuotes(List.of(HEALTH_CHECK_STOCK_CODE)));
        try {
            List<StockQuote> quotes = request.get(HEALTH_CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            recordCheckResult(
                    dataSource.getName(),
                    Capability.QUOTE,
                    quotes != null && !quotes.isEmpty(),
                    System.currentTimeMillis() - startTime,
                    "Empty quote response");
        } catch (TimeoutException ex) {
            request.cancel(true);
            recordTimeout(dataSource.getName(), Capability.QUOTE);
        } catch (ExecutionException ex) {
            suspendIfRateLimited(dataSource, ex);
            recordFailure(dataSource.getName(), Capability.QUOTE, resolveMessage(ex), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            recordFailure(dataSource.getName(), Capability.QUOTE, "Interrupted", ex);
        }
    }

    private void checkDailyKLineSource(MarketDataSource dataSource) {
        long startTime = System.currentTimeMillis();
        Future<List<KLineData>> request = healthCheckExecutor.submit(
                () -> dataSource.getKLineData(
                        HEALTH_CHECK_KLINE_STOCK_CODE, "day", HEALTH_CHECK_KLINE_DAYS));
        try {
            List<KLineData> klines = request.get(HEALTH_CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            recordCheckResult(
                    dataSource.getName(),
                    Capability.KLINE_DAY,
                    klines != null && !klines.isEmpty(),
                    System.currentTimeMillis() - startTime,
                    "Empty K-line response");
        } catch (TimeoutException ex) {
            request.cancel(true);
            recordTimeout(dataSource.getName(), Capability.KLINE_DAY);
        } catch (ExecutionException ex) {
            suspendIfRateLimited(dataSource, ex);
            recordFailure(dataSource.getName(), Capability.KLINE_DAY, resolveMessage(ex), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            recordFailure(dataSource.getName(), Capability.KLINE_DAY, "Interrupted", ex);
        }
    }

    private void recordCheckResult(
            String sourceName,
            Capability capability,
            boolean hasData,
            long responseTime,
            String emptyLabel) {
        if (hasData) {
            healthFor(sourceName, capability).recordSuccess(responseTime);
            if (responseTime > SLOW_RESPONSE_THRESHOLD_MS) {
                log.warn("datasource_slow_response source={} capability={} responseTimeMs={}",
                        sourceName, capability.label, responseTime);
            }
            return;
        }
        log.warn("datasource_health_check_empty source={} capability={} label={}",
                sourceName, capability.label, emptyLabel);
    }

    private void suspendIfRateLimited(MarketDataSource dataSource, Throwable throwable) {
        if (tokenBucketService == null) {
            return;
        }
        tokenBucketService.suspendIfRateLimited(
                budgetFor(dataSource.getName()).provider(), throwable);
    }

    private void recordFailure(
            String sourceName,
            Capability capability,
            String reason,
            Exception exception) {
        healthFor(sourceName, capability).recordFailure(reason);
        log.warn("datasource_health_check_failed source={} capability={} message={}",
                sourceName, capability.label, reason, exception);
    }

    private void recordTimeout(String sourceName, Capability capability) {
        healthFor(sourceName, capability).recordFailure("Timeout");
        log.warn(
                "datasource_health_check_timed_out source={} capability={} timeoutSeconds={}",
                sourceName,
                capability.label,
                HEALTH_CHECK_TIMEOUT_SECONDS);
    }

    private String resolveMessage(ExecutionException exception) {
        return exception.getCause() != null
                ? exception.getCause().getMessage()
                : exception.getMessage();
    }

    private DataSourceHealth healthFor(String sourceName, Capability capability) {
        HealthKey key = new HealthKey(sourceName, capability);
        return healthMap.computeIfAbsent(key, _ -> new DataSourceHealth(sourceName, capability));
    }

    public record DataSourceHealthStatus(
            String sourceName,
            String status,
            int successCount,
            int failureCount,
            int consecutiveFailures,
            long averageLatencyMs,
            String lastError
    ) {
    }

    private record HealthKey(String sourceName, Capability capability) {
    }


    private enum Capability {
        QUOTE("quote"),
        KLINE_DAY("kline:day"),
        KLINE_WEEK("kline:week"),
        KLINE_MONTH("kline:month"),
        KLINE_YEAR("kline:year");

        private static final List<Capability> KLINE_CAPABILITIES = List.of(
                KLINE_DAY, KLINE_WEEK, KLINE_MONTH, KLINE_YEAR);

        private final String label;

        Capability(String label) {
            this.label = label;
        }

        private static Capability fromPeriod(String period) {
            if (period == null) {
                return KLINE_DAY;
            }
            return switch (com.agentinvest.market.util.StockCodeNormalizer.normalizePeriod(period)) {
                case "week" -> KLINE_WEEK;
                case "month" -> KLINE_MONTH;
                case "year" -> KLINE_YEAR;
                default -> KLINE_DAY;
            };
        }
    }

    private static class DataSourceHealth {
        private final String sourceName;
        private final Capability capability;
        private final AtomicInteger successCount = new AtomicInteger();
        private final AtomicInteger failureCount = new AtomicInteger();
        private final AtomicInteger consecutiveFailures = new AtomicInteger();
        private final AtomicLong totalLatency = new AtomicLong();
        private volatile Instant coolDownUntil;
        private volatile String lastError;

        private DataSourceHealth(String sourceName, Capability capability) {
            this.sourceName = sourceName;
            this.capability = capability;
        }

        private void recordSuccess(long latencyMs) {
            successCount.incrementAndGet();
            consecutiveFailures.set(0);
            totalLatency.addAndGet(latencyMs);
            coolDownUntil = null;
            lastError = null;
        }

        private void recordFailure(String error) {
            failureCount.incrementAndGet();
            int failures = consecutiveFailures.incrementAndGet();
            lastError = error;
            if (failures >= FAILURE_THRESHOLD) {
                coolDownUntil = Instant.now().plusSeconds(COOLDOWN_DURATION_SECONDS);
                log.warn("datasource_entering_cooldown source={} capability={} consecutiveFailures={} coolDownSeconds={}",
                        sourceName, capability.label, failures, COOLDOWN_DURATION_SECONDS);
            }
        }

        private boolean isHealthy() {
            if (coolDownUntil != null && Instant.now().isBefore(coolDownUntil)) {
                return false;
            }
            if (coolDownUntil != null) {
                coolDownUntil = null;
                consecutiveFailures.set(0);
            }
            return true;
        }

        private long getAverageLatency() {
            int total = successCount.get();
            return total == 0 ? Long.MAX_VALUE : totalLatency.get() / total;
        }
    }
}
