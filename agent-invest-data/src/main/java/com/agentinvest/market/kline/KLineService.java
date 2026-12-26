package com.agentinvest.market.kline;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;
import com.agentinvest.common.monitor.RuntimeObservations.Quality;
import static com.agentinvest.common.monitor.RuntimeObservations.outcome;
import static com.agentinvest.common.monitor.RuntimeObservations.source;

import com.agentinvest.market.health.DataSourceHealthService;
import com.agentinvest.market.infrastructure.RedisProviderConcurrencyService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.agentinvest.market.infrastructure.ProviderBudget;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.github.benmanes.caffeine.cache.AsyncLoadingCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.kline.KLineAggregator;
import com.stock.crawler.kline.KLineValidator;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.PriceAdjustment;
import com.stock.crawler.util.CrawlerRequestPolicy;
import com.stock.crawler.exception.RequestBudgetExceededException;
import com.stock.crawler.exception.ProviderRateLimitException;
import com.stock.crawler.util.RequestDeadline;
import org.springframework.beans.factory.annotation.Qualifier;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * K线数据服务
 * 负责获取股票 K 线数据，支持 Redis + Caffeine 二级缓存
 */
@Slf4j
@Service
public class KLineService {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private static final String CACHE_KEY_KLINE = "market:kline:v6:";
    private static final String CACHE_KEY_KLINE_STALE = "market:kline:v6:stale:";
    private static final String CACHE_KEY_INDEX_KLINE = "market:kline:index:v6:";
    private static final String CACHE_KEY_INDEX_KLINE_STALE = "market:kline:index:v6:stale:";
    private static final long KLINE_CACHE_TTL_SECONDS = 300;
    private static final long KLINE_STALE_TTL_SECONDS = 604800;
    private static final int KLINE_STALE_MAX_AGE_DAYS = 7;
    private static final String FETCH_METRIC = "agentinvest.market.kline.fetch";
    private static final String RESULT_METRIC = "agentinvest.market.kline.result";

    private final List<MarketDataSource> dataSources;
    private final RedisTemplate<String, Object> redisTemplate;
    private final DataSourceHealthService healthService;
    private final MeterRegistry meterRegistry;
    private final RedisTokenBucketService tokenBucketService;
    private final RedisProviderConcurrencyService concurrencyService;
    private final Duration fetchBudget;
    private final KLineExecutionProperties.AdmissionRetry retryProperties;
    private KLineAdmissionRetryExecutor admissionRetryExecutor;

    @org.springframework.beans.factory.annotation.Autowired
    void setAdmissionRetryExecutor(KLineAdmissionRetryExecutor executor) {
        this.admissionRetryExecutor = executor;
    }
    private final AsyncLoadingCache<String, KLineFetchResult> klineCache;
    private static final ObjectMapper CONVERTER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    public KLineService(
            List<MarketDataSource> dataSources,
            RedisTemplate<String, Object> redisTemplate,
            DataSourceHealthService healthService,
            MeterRegistry meterRegistry,
            RedisTokenBucketService tokenBucketService,
            RedisProviderConcurrencyService concurrencyService,
            @Qualifier("marketKLineExecutor") Executor fetchExecutor,
            KLineExecutionProperties executionProperties) {
        executionProperties.validate();
        this.fetchBudget = executionProperties.getFetchBudget();
        this.retryProperties = executionProperties.getAdmissionRetry();
        this.dataSources = dataSources.stream()
                .sorted(Comparator.comparingInt(MarketDataSource::getPriority))
                .toList();
        this.redisTemplate = redisTemplate;
        this.healthService = healthService;
        this.meterRegistry = meterRegistry;
        this.tokenBucketService = tokenBucketService;
        this.concurrencyService = concurrencyService;

        this.klineCache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(KLINE_CACHE_TTL_SECONDS))
                .maximumSize(500)
                .buildAsync((key, ignoredExecutor) -> {
                    // Start before submission, so time in the bounded queue consumes the same budget.
                    RequestDeadline deadline = RequestDeadline.after(fetchBudget);
                    if (retryProperties.isEnabled() && admissionRetryExecutor != null) {
                        AdmissionRetries retries = new AdmissionRetries();
                        long started = System.nanoTime();
                        var future = admissionRetryExecutor.submit(deadline, (currentDeadline, cancelled) -> {
                            KLineFetchResult result = fetchObserved(key, currentDeadline, retries, cancelled);
                            if (stopped(currentDeadline)) return KLineAdmissionRetryExecutor.Step.done(KLineFetchResult.empty(stopOutcome()));
                            if (!result.data().isEmpty()) return KLineAdmissionRetryExecutor.Step.done(result);
                            Duration delay = retries.next(currentDeadline);
                            return new KLineAdmissionRetryExecutor.Step<>(result, delay);
                        }, KLineFetchResult::empty);
                        future.whenComplete((result, error) -> {
                            if (retries.attempts > 0) meterRegistry.counter("agentinvest.market.kline.admission.retry",
                                    "outcome", error == null && !result.data().isEmpty() ? "recovered" : "exhausted").increment();
                            if (observations != null) observations.record(Signal.KLINE_LOAD,
                                    error != null ? Outcome.FAILED : "rate_limited".equals(result.outcome()) ? Outcome.REJECTED : outcome(result.outcome()),
                                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), retries.attempts, null,
                                    error == null && result.fallback());
                        });
                        return future;
                    }
                    return CompletableFuture.supplyAsync(() -> {
                        KLineFetchResult result = fetchKLineFromDataSource(key, deadline);
                        // Redis permit cleanup and custom providers may return after the budget.
                        return stopped(deadline) ? KLineFetchResult.empty(stopOutcome()) : result;
                    }, fetchExecutor);
                });
    }

    /**
     * 获取 K 线数据
     *
     * @param stockCode 股票代码
     * @param period    周期（day/week/month/year）
     * @param days      天数
     * @return K 线数据列表
     */
    public List<KLineData> getKLineData(String stockCode, String period, int days) {
        return getKLineDataResult(stockCode, period, days).data();
    }

    /**
     * 获取保留来源和降级状态的 K 线结果。
     */
    public KLineQueryResult getKLineDataResult(String stockCode, String period, int days) {
        return getKLineDataResult(stockCode, period, days, false);
    }

    /** 历史报价比较只接受未复权股票价格或指数点位，独立缓存，禁止语义降级。 */
    public KLineQueryResult getUnadjustedKLineDataResult(String stockCode, String period, int days) {
        return getKLineDataResult(stockCode, period, days, true);
    }

    private KLineQueryResult getKLineDataResult(String stockCode, String period, int days, boolean requireUnadjusted) {
        long start = System.nanoTime();
        try {
            KLineQueryResult result = queryKLine(stockCode, period, days, requireUnadjusted);
            if (observations != null) observations.record(Signal.KLINE, "rate_limited".equals(result.outcome()) ? Outcome.REJECTED : outcome(result.outcome()),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), 0,
                    new Quality(Instant.now(), result.asOf() == null ? null : result.asOf().toString(),
                            result.fetchedAt(), result.source(), StockCodeNormalizer.normalizePeriod(period), result.cacheTier(), result.adjustment().name(), result.volumeUnit().name(),
                            result.data().size(), result.stale()));
            return result;
        } catch (RuntimeException ex) {
            if (observations != null) observations.record(Signal.KLINE,
                    ex instanceof IllegalArgumentException ? Outcome.REJECTED : Outcome.FAILED,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            throw ex;
        }
    }

    private KLineQueryResult queryKLine(String stockCode, String period, int days, boolean requireUnadjusted) {
        String normalizedCode = StockCodeNormalizer.normalizeStockCode(stockCode);
        String normalizedPeriod = StockCodeNormalizer.normalizePeriod(period);
        if (Thread.currentThread().isInterrupted()) {
            recordResult(normalizedPeriod, "interrupted");
            return KLineQueryResult.empty("interrupted");
        }
        String cacheKey = freshCacheKey(normalizedCode, normalizedPeriod, days) + (requireUnadjusted ? ":raw" : "");

        // Fresh and stale caches share the same validation boundary and version.
        KLineCacheEntry cached = readValidatedCache(cacheKey, normalizedCode, normalizedPeriod, KLINE_CACHE_TTL_SECONDS, requireUnadjusted);
        if (Thread.currentThread().isInterrupted()) {
            recordResult(normalizedPeriod, "interrupted");
            return KLineQueryResult.empty("interrupted");
        }
        if (cached != null) {
            recordResult(normalizedPeriod, "redis");
            return KLineQueryResult.fresh(cached.data(), cached.source(), cached.fetchedAt(), "redis");
        }

        try {
            String fetchKey = normalizedCode + ":" + normalizedPeriod + ":" + days + (requireUnadjusted ? ":raw" : "");
            CompletableFuture<KLineFetchResult> future = klineCache.get(fetchKey);
            KLineFetchResult fetchResult = future.get(fetchBudget.toNanos(), TimeUnit.NANOSECONDS);
            if (Thread.currentThread().isInterrupted()) {
                recordResult(normalizedPeriod, "interrupted");
                return KLineQueryResult.empty("interrupted");
            }
            List<KLineData> klineData = KLineValidator.validateAndCopy(fetchResult.data(), normalizedCode, normalizedPeriod);

            if (!klineData.isEmpty()) {
                KLineCacheEntry entry = new KLineCacheEntry(klineData, fetchResult.source(), fetchResult.fetchedAt());
                cacheUntil(cacheKey, entry, KLINE_CACHE_TTL_SECONDS);
                cacheUntil(staleCacheKey(normalizedCode, normalizedPeriod, days) + (requireUnadjusted ? ":raw" : ""), entry, KLINE_STALE_TTL_SECONDS);
                recordResult(normalizedPeriod, "fresh");
                return KLineQueryResult.fresh(klineData, entry.source(), entry.fetchedAt(), "loader");
            }
            klineCache.synchronous().invalidate(fetchKey);
            KLineQueryResult result = getStaleOrEmpty(
                    normalizedCode, normalizedPeriod, days, fetchResult.outcome(), requireUnadjusted);
            Failure failure = fetchResult.failure();
            if (failure == null || "interrupted".equals(result.outcome())) {
                return result;
            }
            return result.withFailureDetails(failure.source(), failure.reason(), failure.retryAt());
        } catch (RejectedExecutionException ex) {
            return getStaleOrEmpty(normalizedCode, normalizedPeriod, days, "busy", requireUnadjusted);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("market_kline_fetch_interrupted stockCode={} period={} days={} message={}",
                    normalizedCode, normalizedPeriod, days, ex.getMessage(), ex);
            return getStaleOrEmpty(normalizedCode, normalizedPeriod, days, "interrupted", requireUnadjusted);
        } catch (TimeoutException ex) {
            log.warn("market_kline_fetch_timeout stockCode={} period={} days={} message={}",
                    normalizedCode, normalizedPeriod, days, ex.getMessage(), ex);
            return getStaleOrEmpty(normalizedCode, normalizedPeriod, days, "timeout", requireUnadjusted);
        } catch (ExecutionException ex) {
            log.warn("market_kline_fetch_failed stockCode={} period={} days={} message={}",
                    normalizedCode, normalizedPeriod, days, ex.getMessage(), ex);
            return getStaleOrEmpty(normalizedCode, normalizedPeriod, days, "error", requireUnadjusted);
        }
    }

    /**
     * 从数据源获取 K 线（使用健康检查服务智能选择）
     */
    private KLineFetchResult fetchKLineFromDataSource(String key, RequestDeadline deadline) {
        long started = System.nanoTime();
        try {
            var result = fetchObserved(key, deadline, null, () -> false);
            if (observations != null) observations.record(Signal.KLINE_LOAD, "rate_limited".equals(result.outcome()) ? Outcome.REJECTED : outcome(result.outcome()),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), 0, null, result.fallback());
            return result;
        } catch (RuntimeException ex) {
            if (observations != null) observations.record(Signal.KLINE_LOAD, Outcome.FAILED,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            throw ex;
        }
    }

    private KLineFetchResult fetchObserved(String key, RequestDeadline deadline, AdmissionRetries retries, java.util.function.BooleanSupplier cancelled) {
        if ((cancelled.getAsBoolean() || stopped(deadline))) return KLineFetchResult.empty(stopOutcome());
        String[] parts = key.split(":");
        if (parts.length != 3 && parts.length != 4) {
            return KLineFetchResult.empty("invalid_request");
        }
        boolean requireUnadjusted = parts.length == 4 && "raw".equals(parts[3]);
        String stockCode = parts[0];
        String period = parts[1];
        int days;
        try {
            days = Integer.parseInt(parts[2]);
        } catch (NumberFormatException ex) {
            log.warn("market_kline_key_invalid key={} daysPart={} message={}", key, parts[2], ex.getMessage());
            return KLineFetchResult.empty("invalid_request");
        }

        List<MarketDataSource> healthySources = healthService.getAvailableKLineSources(period).stream()
                .filter(source -> source.supportsKLine(stockCode, "day"))
                .toList();
        List<MarketDataSource> fallbackSources = dataSources.stream()
                .filter(source -> source.supportsKLine(stockCode, "day"))
                .toList();
        if (healthySources.isEmpty()) {
            log.warn("market_all_sources_unhealthy_kline falling_back_to_original key={}", key);
        }
        // 健康源优先；若其不支持具体证券或返回空数据，继续尝试其余日 K 数据源。
        // 指数 K 线就是这一类场景：部分股票源会有意跳过指数代码。
        LinkedHashSet<MarketDataSource> sourcesToTry = new LinkedHashSet<>(healthySources);
        sourcesToTry.addAll(fallbackSources);
        List<MarketDataSource> availableSources = retries != null && retries.selected != null
                ? List.of(retries.selected) : List.copyOf(sourcesToTry);

        int requiredDailyBars = KLineAggregator.requiredDailyBars(period, days);
        Failure failure = retries != null && retries.failure != null ? retries.failure
                : new Failure(availableSources.isEmpty() ? "unavailable" : "empty", null, null, null);
        int sourceAttempts = 0;
        for (MarketDataSource dataSource : availableSources) {
            if ((cancelled.getAsBoolean() || stopped(deadline))) return KLineFetchResult.empty(stopOutcome());
            if (!dataSource.isAvailable()) {
                failure = preferFailure(failure, new Failure("unavailable", dataSource.getName(), null, null));
                continue;
            }

            ProviderBudget budget = budgetFor(dataSource.getName());
            if ((cancelled.getAsBoolean() || stopped(deadline))) return KLineFetchResult.empty(stopOutcome());
            RedisProviderConcurrencyService.Permit permit = null;
            if (concurrencyService != null) {
                Optional<RedisProviderConcurrencyService.Permit> acquired = concurrencyService.tryAcquire(
                        budget.provider(), providerConcurrency(budget.provider()), fetchBudget.plusSeconds(1), deadline);
                if (acquired.isEmpty()) {
                    log.debug("market_kline_provider_concurrency_rejected provider={} key={}", budget.provider(), key);
                    Instant retryAt = Instant.now().plusSeconds(1);
                    failure = preferFailure(failure, new Failure("busy", dataSource.getName(), null, retryAt));
                    if (retries != null) retries.defer(dataSource, retryAt);
                    continue;
                }
                permit = acquired.orElseThrow();
            }

            long startTime = System.currentTimeMillis();
            try (RedisProviderConcurrencyService.Permit _ = permit) {
                if ((cancelled.getAsBoolean() || stopped(deadline))) return KLineFetchResult.empty(stopOutcome());
                if (tokenBucketService != null) {
                    var admission = tokenBucketService.acquire(budget.provider(), budget.refillPeriod(), budget.burst());
                    if (!admission.allowed()) {
                        String rejectedOutcome = "coordination_unavailable".equals(admission.reason()) ? "unavailable" : "rate_limited";
                        log.debug("market_kline_provider_rejected provider={} key={} reason={} retryAt={}",
                                budget.provider(), key, admission.reason(), admission.retryAt());
                        recordFetch(dataSource.getName(), period,
                                "local_rate_limit".equals(admission.reason()) ? "budget_exhausted" : rejectedOutcome, 0);
                        failure = preferFailure(failure, new Failure(
                                rejectedOutcome, dataSource.getName(), admission.reason(), admission.retryAt()));
                        if (retries != null && "local_rate_limit".equals(admission.reason()) && admission.retryAt() != null) {
                            retries.defer(dataSource, admission.retryAt());
                        }
                        continue;
                    }
                }

                if ((cancelled.getAsBoolean() || stopped(deadline))) return KLineFetchResult.empty(stopOutcome());
                sourceAttempts++;
                List<KLineData> dailyKlines = KLineValidator.validateAndCopy(
                        dataSource.getKLineData(stockCode, "day",
                                Math.min(requiredDailyBars, dataSource.maxDailyKLineBars()),
                                CrawlerRequestPolicy.interactive().withDeadline(deadline)), stockCode, "day");
                if ((cancelled.getAsBoolean() || stopped(deadline))) return KLineFetchResult.empty(stopOutcome());
                long latency = System.currentTimeMillis() - startTime;

                if (!dailyKlines.isEmpty()) {
                    if (requireUnadjusted && !hasUnadjustedBasis(dailyKlines)) {
                        failure = preferFailure(failure, new Failure("incompatible_basis", dataSource.getName(), null, null));
                        recordFetch(dataSource.getName(), period, "incompatible_basis", latency);
                        continue;
                    }
                    List<KLineData> klines = KLineAggregator.aggregateRecentWindow(dailyKlines, period, days);
                    if (klines.isEmpty()) {
                        recordFetch(dataSource.getName(), period, "empty", latency);
                        continue;
                    }
                    healthService.markKLineSuccess(dataSource.getName(), period, latency);
                    recordFetch(dataSource.getName(), period, "fresh", latency);
                    log.debug("market_kline_fetched source={} key={} latencyMs={}",
                            dataSource.getName(), key, latency);
                    return KLineFetchResult.success(klines, dataSource.getName(), sourceAttempts > 1);
                }
                recordFetch(dataSource.getName(), period, "empty", latency);
            } catch (RuntimeException ex) {
                if (Thread.currentThread().isInterrupted()) return KLineFetchResult.empty("interrupted");
                long latency = System.currentTimeMillis() - startTime;
                var rateLimit = findRateLimit(ex);
                String outcome = rateLimit != null ? "rate_limited" : isTimeout(ex) ? "timeout" : "error";
                failure = preferFailure(failure, new Failure(outcome, dataSource.getName(), rateLimit == null ? null : "upstream_cooldown",
                        rateLimit == null ? null : Instant.now().plus(rateLimit.getRetryAfter())));
                recordFetch(dataSource.getName(), period, isBudgetExhausted(ex) ? "budget_exhausted"
                        : RuntimeObservations.failure(ex) == Outcome.RATE_LIMITED ? "rate_limited"
                        : ex instanceof IllegalArgumentException ? "invalid_data" : outcome, latency);
                if (isBudgetExhausted(ex)) {
                    log.debug("market_kline_budget_exhausted source={} period={}", dataSource.getName(), period);
                    continue;
                }
                logKLineSourceFailure(dataSource, stockCode, period, days, ex);
                healthService.markKLineFailure(dataSource.getName(), period, ex.getMessage());
                if (tokenBucketService != null) {
                    tokenBucketService.suspendIfRateLimited(budget.provider(), ex);
                }
            }
        }
        if (retries != null) retries.failure = failure;
        return KLineFetchResult.failed(failure);
    }

    private boolean stopped(RequestDeadline deadline) {
        return Thread.currentThread().isInterrupted() || deadline.expired();
    }

    private String stopOutcome() {
        return Thread.currentThread().isInterrupted() ? "interrupted" : "timeout";
    }

    private record Failure(String outcome, String source, String reason, Instant retryAt) {}

    private Failure preferFailure(Failure current, Failure candidate) {
        int comparison = Integer.compare(failurePriority(candidate.outcome()), failurePriority(current.outcome()));
        Failure selected = comparison > 0 || (comparison == 0 && current.reason() == null) ? candidate : current;
        // 来源、原因和 retryAt 必须来自同一次失败。
        return selected;
    }

    private record RetryCandidate(MarketDataSource source, Instant retryAt, long order) {}

    private final class AdmissionRetries {
        private final java.util.PriorityQueue<RetryCandidate> candidates = new java.util.PriorityQueue<>(
                Comparator.comparing(RetryCandidate::retryAt).thenComparingLong(RetryCandidate::order));
        private long order;
        private long waitNanos;
        private volatile int attempts;
        private MarketDataSource selected;
        private Failure failure;

        private void defer(MarketDataSource source, Instant retryAt) {
            candidates.add(new RetryCandidate(source, retryAt, order++));
        }

        private Duration next(RequestDeadline deadline) {
            if (attempts >= retryProperties.getMaxAttempts()) return null;
            RetryCandidate candidate = candidates.poll();
            if (candidate == null) return null;
            long delay = Math.max(0L, Duration.between(Instant.now(), candidate.retryAt()).toNanos());
            try {
                if (delay > retryProperties.getMaxTotalWait().toNanos() - waitNanos
                        || delay + retryProperties.getMinRequestBudget().toNanos() > deadline.remainingNanos()) return null;
            } catch (RequestBudgetExceededException ex) {
                return null;
            } catch (java.io.InterruptedIOException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
            waitNanos += delay;
            attempts++;
            selected = candidate.source();
            return Duration.ofNanos(delay);
        }
    }

    private ProviderRateLimitException findRateLimit(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof ProviderRateLimitException limited) return limited;
        }
        return null;
    }

    private int failurePriority(String outcome) {
        return switch (outcome) {
            case "incompatible_basis" -> 7;
            case "timeout" -> 6;
            case "error" -> 5;
            case "rate_limited" -> 4;
            case "busy" -> 3;
            case "unavailable" -> 2;
            case "empty" -> 1;
            default -> 0;
        };
    }

    private int providerConcurrency(String provider) {
        return "tencent".equals(provider) ? 2 : 1;
    }

    private ProviderBudget budgetFor(String sourceName) {
        return ProviderBudget.forSource(sourceName);
    }


    private void logKLineSourceFailure(
            MarketDataSource dataSource,
            String stockCode,
            String period,
            int days,
            RuntimeException ex) {
        if (isExpectedUpstreamFailure(ex)) {
            log.warn(
                    "market_data_source_kline_failed source={} stockCode={} period={} days={} errorType={} message={} fallbackNextSource=true",
                    dataSource.getName(),
                    stockCode,
                    period,
                    days,
                    rootErrorType(ex),
                    ex.getMessage());
            log.debug(
                    "market_data_source_kline_failed_stacktrace source={} stockCode={} period={} days={}",
                    dataSource.getName(),
                    stockCode,
                    period,
                    days,
                    ex);
            return;
        }
        log.warn("market_data_source_kline_failed source={} stockCode={} period={} days={} message={}",
                dataSource.getName(), stockCode, period, days, ex.getMessage(), ex);
    }

    private boolean isExpectedUpstreamFailure(Throwable throwable) {
        return throwable instanceof com.stock.crawler.exception.MarketDataAccessException
                || isTimeout(throwable);
    }

    private String rootErrorType(Throwable throwable) {
        Throwable current = throwable;
        Throwable root = throwable;
        while (current != null) {
            root = current;
            current = current.getCause();
        }
        return root.getClass().getSimpleName();
    }

    private KLineQueryResult getStaleOrEmpty(
            String stockCode,
            String period,
            int days,
            String outcome, boolean requireUnadjusted) {
        // An interrupted caller must not start another blocking Redis read for stale fallback.
        if (Thread.currentThread().isInterrupted()) {
            recordResult(period, "interrupted");
            return KLineQueryResult.empty("interrupted");
        }
        KLineCacheEntry stale = readValidatedCache(staleCacheKey(stockCode, period, days) + (requireUnadjusted ? ":raw" : ""),
                stockCode, period, KLINE_STALE_TTL_SECONDS, requireUnadjusted);
        if (stale != null) {
            recordResult(period, "stale");
            log.warn(
                    "market_kline_stale_served stockCode={} period={} days={} staleMaxAgeDays={} intentionalDegradation=true",
                    stockCode,
                    period,
                    days,
                    KLINE_STALE_MAX_AGE_DAYS);
            return KLineQueryResult.stale(stale.data(), stale.source(), stale.fetchedAt(), outcome);
        }
        String safeOutcome = outcome == null || outcome.isBlank() ? "empty" : outcome;
        recordResult(period, safeOutcome);
        return KLineQueryResult.empty(safeOutcome);
    }

    private KLineCacheEntry readValidatedCache(String key, String stockCode, String period, long maxAgeSeconds, boolean requireUnadjusted) {
        Object cached = safeRedisGet(key);
        if (cached == null) return null;
        try {
            KLineCacheEntry entry = CONVERTER.convertValue(cached, KLineCacheEntry.class);
            Instant now = Instant.now();
            if (entry != null && entry.source() != null && !entry.source().isBlank()
                    && entry.fetchedAt() != null && !entry.fetchedAt().isAfter(now)
                    && entry.fetchedAt().plusSeconds(maxAgeSeconds).isAfter(now)) {
                List<KLineData> rows = KLineValidator.validateAndCopy(entry.data(), stockCode, period);
                if (!rows.isEmpty() && (!requireUnadjusted || hasUnadjustedBasis(rows))) return new KLineCacheEntry(rows, entry.source(), entry.fetchedAt());
            }
        } catch (IllegalArgumentException ex) {
            log.warn("market_kline_cache_invalid key={} evicting=true", key);
        }
        safeRedisDelete(key);
        return null;
    }

    private boolean hasUnadjustedBasis(List<KLineData> rows) {
        return rows.stream().allMatch(row -> row.getAdjustment() == PriceAdjustment.UNADJUSTED
                || row.getAdjustment() == PriceAdjustment.INDEX);
    }

    private void cacheUntil(String key, KLineCacheEntry entry, long maxAgeSeconds) {
        Duration remaining = Duration.between(Instant.now(), entry.fetchedAt().plusSeconds(maxAgeSeconds));
        if (remaining.isPositive()) safeRedisSet(key, entry, remaining);
    }

    private String freshCacheKey(String stockCode, String period, int days) {
        return (isIndexCode(stockCode) ? CACHE_KEY_INDEX_KLINE : CACHE_KEY_KLINE)
                + stockCode + ":" + period + ":" + days;
    }

    private String staleCacheKey(String stockCode, String period, int days) {
        return (isIndexCode(stockCode) ? CACHE_KEY_INDEX_KLINE_STALE : CACHE_KEY_KLINE_STALE)
                + stockCode + ":" + period + ":" + days;
    }

    private boolean isIndexCode(String stockCode) {
        return stockCode != null && (stockCode.matches("^sh000\\d{3}$")
                || stockCode.matches("^sz399\\d{3}$"));
    }

    private Object safeRedisGet(String key) {
        if (Thread.currentThread().isInterrupted()) return null;
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (RuntimeException ex) {
            log.warn("redis_get_failed key={} message={}", key, ex.getMessage(), ex);
            return null;
        }
    }

    private void safeRedisDelete(String key) {
        if (Thread.currentThread().isInterrupted()) return;
        try {
            redisTemplate.delete(key);
        } catch (RuntimeException ex) {
            log.warn("redis_delete_failed key={} message={}", key, ex.getMessage(), ex);
        }
    }

    /**
     * Redis 缓存用通用 JSON RedisSerializer 反序列化，
     * JSON 对象会变成 LinkedHashMap 而非 KLineData，需显式转换。
     */
    private void safeRedisSet(String key, Object value, Duration ttl) {
        if (Thread.currentThread().isInterrupted()) return;
        try {
            redisTemplate.opsForValue().set(key, value, ttl);
        } catch (RuntimeException ex) {
            log.warn("redis_set_failed key={} message={}", key, ex.getMessage(), ex);
        }
    }

    private void recordFetch(String source, String period, String outcome, long latencyMs) {
        if (observations != null) observations.record(source("kline", source), outcome(outcome), latencyMs);
        meterRegistry.timer(
                        FETCH_METRIC,
                        "source", source,
                        "period", period,
                        "outcome", outcome)
                .record(latencyMs, TimeUnit.MILLISECONDS);
    }

    private void recordResult(String period, String result) {
        meterRegistry.counter(RESULT_METRIC, "period", period, "result", result).increment();
    }

    private boolean isBudgetExhausted(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof RequestBudgetExceededException) return true;
        }
        return false;
    }

    private boolean isTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof TimeoutException
                    || current instanceof java.net.SocketTimeoutException
                    || current instanceof java.net.http.HttpTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private record KLineFetchResult(List<KLineData> data, String outcome, String source, Instant fetchedAt,
            boolean fallback, Failure failure) {

        private static KLineFetchResult failed(Failure failure) {
            return new KLineFetchResult(Collections.emptyList(), failure.outcome(), null, null, false, failure);
        }

        private static KLineFetchResult success(List<KLineData> data, String source, boolean fallback) {
            return new KLineFetchResult(data, "fresh", source, Instant.now(), fallback, null);
        }

        private static KLineFetchResult empty(String outcome) {
            return new KLineFetchResult(Collections.emptyList(), outcome, null, null, false, null);
        }
    }
}
