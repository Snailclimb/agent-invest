package com.agentinvest.market.calendar;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.TradingCalendarDay;
import com.stock.crawler.model.TradingCalendarSnapshot;
import com.stock.crawler.model.TradingDayStatus;
import com.stock.crawler.service.AStockDataClient;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A 股交易日历的本地快照、Redis 最近成功快照和刷新编排。
 */
@Slf4j
@Service
public class TradingCalendarCacheService {

    static final int CACHE_SCHEMA_VERSION = 1;
    private static final String CACHE_KEY_PREFIX = "market:calendar:cn-a:";
    private static final String MARKET_ZONE = "Asia/Shanghai";
    private static final String WEEKEND_SOURCE = "calendar:weekend";
    private static final String UNKNOWN_SOURCE = "calendar:none";

    private final AStockDataClient aStockDataClient;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final MarketCalendarProperties properties;
    private final Clock clock;
    private final AtomicReference<Map<YearMonth, TradingCalendarCacheEnvelope>> snapshots =
            new AtomicReference<>(Map.of());
    private final AtomicReference<String> lastSourceFailure = new AtomicReference<>("none");
    private final AtomicReference<String> lastRedisState = new AtomicReference<>("not_checked");
    private final AtomicReference<Instant> lastSuccessfulRefresh = new AtomicReference<>();
    private final AtomicInteger currentDayKnown = new AtomicInteger(0);
    private final AtomicLong lastUnknownLogAtMs = new AtomicLong(Long.MIN_VALUE);
    private final AtomicBoolean unknownActive = new AtomicBoolean(false);
    private final AtomicBoolean refreshInProgress = new AtomicBoolean(false);

    public TradingCalendarCacheService(
            AStockDataClient aStockDataClient,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            MarketCalendarProperties properties,
            Clock clock) {
        this.aStockDataClient = aStockDataClient;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.properties = properties;
        this.clock = clock;
        Gauge.builder("agentinvest.market.calendar.current_day_known",
                        currentDayKnown, AtomicInteger::get)
                .description("Whether the current A-share trading day status is known")
                .register(meterRegistry);
    }

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        if (!properties.isEnabled()) {
            return;
        }
        YearMonth currentMonth = currentMonth();
        loadMonthFromRedis(currentMonth);
        loadMonthFromRedis(currentMonth.plusMonths(1));
        runRefreshIfIdle("startup", () -> {
            refreshMonth(currentMonth);
            refreshMonth(currentMonth.plusMonths(1));
        });
    }

    @Async
    @Scheduled(scheduler = "batchTaskScheduler",
            cron = "${app.market-calendar.refresh-cron:0 40 8 * * *}",
            zone = MARKET_ZONE)
    public void refreshCurrentAndNextMonth() {
        if (!properties.isEnabled()) {
            return;
        }
        YearMonth currentMonth = currentMonth();
        runRefreshIfIdle("daily", () -> {
            refreshMonth(currentMonth);
            refreshMonth(currentMonth.plusMonths(1));
        });
    }

    @Async
    @Scheduled(scheduler = "batchTaskScheduler",
            fixedDelayString = "${app.market-calendar.recovery-delay-ms:300000}",
            initialDelayString = "${app.market-calendar.recovery-delay-ms:300000}")
    public void recoverMissingCurrentMonth() {
        if (!properties.isEnabled()) {
            return;
        }
        YearMonth currentMonth = currentMonth();
        if (snapshots.get().containsKey(currentMonth)) {
            return;
        }
        runRefreshIfIdle("recovery", () -> {
            if (snapshots.get().containsKey(currentMonth)) {
                return;
            }
            loadMonthFromRedis(currentMonth);
            if (!snapshots.get().containsKey(currentMonth)) {
                refreshMonth(currentMonth);
            }
        });
    }

    public TradingDayDecision resolve(LocalDate date) {
        TradingDayDecision localDecision = resolveFromLocalSnapshot(date);
        if (localDecision != null) {
            return known(localDecision);
        }
        if (date == null) {
            return unknown(null);
        }

        loadMonthFromRedis(YearMonth.from(date));
        localDecision = resolveFromLocalSnapshot(date);
        return localDecision == null ? unknown(date) : known(localDecision);
    }

    /**
     * 只读取进程内快照，供高频预警扫描使用。
     */
    public TradingDayDecision resolveLocal(LocalDate date) {
        TradingDayDecision decision = resolveFromLocalSnapshot(date);
        return decision == null ? unknown(date) : known(decision);
    }

    private TradingDayDecision resolveFromLocalSnapshot(LocalDate date) {
        if (date == null) {
            return null;
        }
        DayOfWeek dayOfWeek = date.getDayOfWeek();
        if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
            return new TradingDayDecision(TradingDayStatus.CLOSED, WEEKEND_SOURCE, null);
        }

        TradingCalendarCacheEnvelope envelope = snapshots.get().get(YearMonth.from(date));
        if (envelope == null) {
            return null;
        }
        TradingCalendarDay day = envelope.snapshot().days().stream()
                .filter(candidate -> candidate.date().equals(date))
                .findFirst()
                .orElse(null);
        if (day == null || day.status() == TradingDayStatus.UNKNOWN) {
            return null;
        }
        return new TradingDayDecision(day.status(), envelope.source(), envelope.fetchedAt());
    }

    void refreshMonth(YearMonth month) {
        DataResult<TradingCalendarSnapshot> result;
        try {
            result = aStockDataClient.getTradingCalendar(month);
        } catch (RuntimeException ex) {
            lastSourceFailure.set(ex.getClass().getSimpleName() + ":" + ex.getMessage());
            recordRefresh("calendar:all", "failure");
            log.warn("market_calendar_refresh_failed month={} message={}",
                    month, ex.getMessage(), ex);
            return;
        }
        if (result == null || !result.isSuccess() || result.getData() == null) {
            String source = result == null ? "calendar:all" : safeSource(result.getSource());
            String message = result == null ? "null_result" : result.getMessage();
            lastSourceFailure.set(source + ":" + message);
            recordRefresh(source, "failure");
            log.warn("market_calendar_refresh_failed month={} source={} message={}",
                    month, source, message);
            return;
        }

        try {
            validateSnapshot(month, result.getData());
            Instant fetchedAt = result.getFetchedAt() != null
                    ? result.getFetchedAt()
                    : Instant.now(clock);
            TradingCalendarCacheEnvelope envelope = new TradingCalendarCacheEnvelope(
                    CACHE_SCHEMA_VERSION,
                    result.getData(),
                    safeSource(result.getSource()),
                    fetchedAt);
            putLocal(month, envelope);
            writeRedis(month, envelope);
            lastSuccessfulRefresh.set(fetchedAt);
            lastSourceFailure.set("none");
            recordRefresh(envelope.source(), "success");
        } catch (RuntimeException ex) {
            lastSourceFailure.set("invalid_snapshot:" + ex.getMessage());
            recordRefresh(safeSource(result.getSource()), "invalid");
            log.warn("market_calendar_snapshot_rejected month={} source={} message={}",
                    month, result.getSource(), ex.getMessage(), ex);
        }
    }

    private void runRefreshIfIdle(String trigger, Runnable refreshAction) {
        if (!refreshInProgress.compareAndSet(false, true)) {
            log.info("market_calendar_refresh_skipped trigger={} reason=in_progress", trigger);
            return;
        }
        try {
            refreshAction.run();
        } finally {
            refreshInProgress.set(false);
        }
    }

    void loadMonthFromRedis(YearMonth month) {
        Object cached;
        try {
            cached = redisTemplate.opsForValue().get(cacheKey(month));
            lastRedisState.set(cached == null ? "miss" : "hit");
        } catch (RuntimeException ex) {
            lastRedisState.set("failure:" + ex.getClass().getSimpleName());
            log.warn("market_calendar_redis_read_failed month={} message={}",
                    month, ex.getMessage(), ex);
            return;
        }
        if (cached == null) {
            return;
        }

        try {
            TradingCalendarCacheEnvelope envelope = cached instanceof TradingCalendarCacheEnvelope typed
                    ? typed
                    : objectMapper.convertValue(cached, TradingCalendarCacheEnvelope.class);
            if (envelope.schemaVersion() != CACHE_SCHEMA_VERSION) {
                throw new IllegalArgumentException(
                        "unsupported cache schema " + envelope.schemaVersion());
            }
            validateSnapshot(month, envelope.snapshot());
            putLocal(month, envelope);
        } catch (RuntimeException ex) {
            lastRedisState.set("invalid:" + ex.getClass().getSimpleName());
            log.warn("market_calendar_redis_snapshot_rejected month={} message={}",
                    month, ex.getMessage(), ex);
        }
    }

    private void writeRedis(
            YearMonth month,
            TradingCalendarCacheEnvelope envelope) {
        try {
            redisTemplate.opsForValue().set(
                    cacheKey(month),
                    envelope,
                    Duration.ofDays(properties.getCacheTtlDays()));
            lastRedisState.set("write_success");
        } catch (RuntimeException ex) {
            lastRedisState.set("write_failure:" + ex.getClass().getSimpleName());
            log.warn("market_calendar_redis_write_failed month={} message={}",
                    month, ex.getMessage(), ex);
        }
    }

    private void validateSnapshot(
            YearMonth expectedMonth,
            TradingCalendarSnapshot snapshot) {
        if (snapshot == null || !expectedMonth.equals(snapshot.month())) {
            throw new IllegalArgumentException("calendar snapshot month mismatch");
        }
        if (snapshot.days().size() != expectedMonth.lengthOfMonth()) {
            throw new IllegalArgumentException("calendar snapshot has incomplete coverage");
        }
        Set<LocalDate> dates = new HashSet<>();
        for (TradingCalendarDay day : snapshot.days()) {
            if (day == null
                    || day.date() == null
                    || !YearMonth.from(day.date()).equals(expectedMonth)
                    || day.status() == null
                    || day.status() == TradingDayStatus.UNKNOWN
                    || !dates.add(day.date())) {
                throw new IllegalArgumentException("calendar snapshot contains invalid day");
            }
        }
        for (int day = 1; day <= expectedMonth.lengthOfMonth(); day++) {
            if (!dates.contains(expectedMonth.atDay(day))) {
                throw new IllegalArgumentException("calendar snapshot is missing a date");
            }
        }
    }

    private void putLocal(
            YearMonth month,
            TradingCalendarCacheEnvelope envelope) {
        snapshots.updateAndGet(current -> {
            Map<YearMonth, TradingCalendarCacheEnvelope> updated = new HashMap<>(current);
            updated.put(month, envelope);
            return Map.copyOf(updated);
        });
    }

    private TradingDayDecision known(TradingDayDecision decision) {
        currentDayKnown.set(1);
        recordLookup(decision.status(), decision.source());
        if (unknownActive.getAndSet(false)) {
            log.info("market_calendar_recovered source={} fetchedAt={}",
                    decision.source(), decision.fetchedAt());
        }
        return decision;
    }

    private TradingDayDecision unknown(LocalDate date) {
        currentDayKnown.set(0);
        unknownActive.set(true);
        recordLookup(TradingDayStatus.UNKNOWN, UNKNOWN_SOURCE);
        logUnknownIfDue(date);
        return new TradingDayDecision(TradingDayStatus.UNKNOWN, UNKNOWN_SOURCE, null);
    }

    private void logUnknownIfDue(LocalDate date) {
        long nowMs = clock.millis();
        long intervalMs = Duration.ofMinutes(properties.getUnknownLogIntervalMinutes()).toMillis();
        long previous = lastUnknownLogAtMs.get();
        if (previous != Long.MIN_VALUE && nowMs - previous < intervalMs) {
            return;
        }
        if (lastUnknownLogAtMs.compareAndSet(previous, nowMs)) {
            log.warn("market_calendar_unknown date={} redisState={} lastSuccessfulRefresh={} sourceFailure={}",
                    date, lastRedisState.get(), lastSuccessfulRefresh.get(), lastSourceFailure.get());
        }
    }

    private void recordLookup(TradingDayStatus status, String source) {
        meterRegistry.counter(
                        "agentinvest.market.calendar.lookup",
                        "status", status.name().toLowerCase(),
                        "source", safeSource(source))
                .increment();
    }

    private void recordRefresh(String source, String outcome) {
        meterRegistry.counter(
                        "agentinvest.market.calendar.refresh",
                        "source", safeSource(source),
                        "outcome", outcome)
                .increment();
    }

    private String cacheKey(YearMonth month) {
        return CACHE_KEY_PREFIX + month;
    }

    private YearMonth currentMonth() {
        return YearMonth.now(clock.withZone(ZoneId.of(MARKET_ZONE)));
    }

    private String safeSource(String source) {
        return source == null || source.isBlank() ? "unknown" : source;
    }
}
