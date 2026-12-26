package com.agentinvest.market.calendar;

import com.agentinvest.market.MarketDataService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.TradingCalendarDay;
import com.stock.crawler.model.TradingCalendarSnapshot;
import com.stock.crawler.model.TradingDayStatus;
import com.stock.crawler.service.AStockDataClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.scheduling.annotation.Async;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class TradingCalendarCacheServiceTest {

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final YearMonth JULY_2026 = YearMonth.of(2026, 7);
    private static final LocalDate TRADING_DAY = LocalDate.of(2026, 7, 10);

    @Mock
    private AStockDataClient aStockDataClient;
    @Mock
    private RedisTemplate<String, Object> redisTemplate;
    @Mock
    private ValueOperations<String, Object> valueOperations;

    private TradingCalendarCacheService service;
    private SimpleMeterRegistry meterRegistry;

    @Test
    void doesNotDependOnTheMarketDataFacade() {
        boolean hasFacadeDependency = Arrays.stream(
                        TradingCalendarCacheService.class.getDeclaredConstructors())
                .flatMap(constructor -> Arrays.stream(constructor.getParameterTypes()))
                .anyMatch(MarketDataService.class::equals);

        assertThat(hasFacadeDependency).isFalse();
    }

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        MarketCalendarProperties properties = new MarketCalendarProperties();
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        Clock clock = Clock.fixed(
                Instant.parse("2026-07-11T02:00:00Z"), MARKET_ZONE);
        meterRegistry = new SimpleMeterRegistry();
        service = new TradingCalendarCacheService(
                aStockDataClient,
                redisTemplate,
                objectMapper,
                meterRegistry,
                properties,
                clock);
    }

    @Test
    void refreshStoresAValidatedSnapshotInMemoryAndRedis() {
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(DataResult.success(snapshot(TradingDayStatus.OPEN), "calendar:szse", 5));

        service.refreshMonth(JULY_2026);

        assertThat(service.resolve(TRADING_DAY).status()).isEqualTo(TradingDayStatus.OPEN);
        verify(valueOperations).set(
                eq("market:calendar:cn-a:2026-07"),
                any(TradingCalendarCacheEnvelope.class),
                eq(Duration.ofDays(400)));
    }

    @Test
    void failedRefreshDoesNotOverwriteTheLastSuccessfulSnapshot() {
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(
                        DataResult.success(snapshot(TradingDayStatus.OPEN), "calendar:szse", 5),
                        DataResult.failure("calendar:szse-eastmoney", "unavailable", 10));

        service.refreshMonth(JULY_2026);
        service.refreshMonth(JULY_2026);

        assertThat(service.resolve(TRADING_DAY).status()).isEqualTo(TradingDayStatus.OPEN);
    }

    @Test
    void loadsTheLastSuccessfulSnapshotFromRedis() {
        TradingCalendarCacheEnvelope cached = new TradingCalendarCacheEnvelope(
                1,
                snapshot(TradingDayStatus.CLOSED),
                "calendar:szse",
                Instant.parse("2026-07-01T00:00:00Z"));
        when(valueOperations.get("market:calendar:cn-a:2026-07")).thenReturn(cached);

        service.loadMonthFromRedis(JULY_2026);

        TradingDayDecision decision = service.resolve(TRADING_DAY);
        assertThat(decision.status()).isEqualTo(TradingDayStatus.CLOSED);
        assertThat(decision.source()).isEqualTo("calendar:szse");
    }

    @Test
    void returnsUnknownWithoutAnySnapshotCoverage() {
        TradingDayDecision decision = service.resolve(TRADING_DAY);

        assertThat(decision.status()).isEqualTo(TradingDayStatus.UNKNOWN);
        verify(valueOperations).get("market:calendar:cn-a:2026-07");
    }

    @Test
    void unknownCalendarStatusIsLoggedAsWarning(CapturedOutput output) {
        TradingDayDecision decision = service.resolveLocal(TRADING_DAY);

        assertThat(decision.status()).isEqualTo(TradingDayStatus.UNKNOWN);
        assertThat(output).contains("WARN");
        assertThat(output).contains("market_calendar_unknown date=2026-07-10");
        assertThat(output).doesNotContain("ERROR");
    }

    @Test
    void localLookupReturnsUnknownWithoutReadingRedis() {
        TradingDayDecision decision = service.resolveLocal(TRADING_DAY);

        assertThat(decision.status()).isEqualTo(TradingDayStatus.UNKNOWN);
        verify(valueOperations, never()).get(anyString());
    }

    @Test
    void redisWriteFailureDoesNotDiscardTheLocalSnapshot() {
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(DataResult.success(snapshot(TradingDayStatus.OPEN), "calendar:szse", 5));
        doThrow(new IllegalStateException("redis unavailable"))
                .when(valueOperations)
                .set(anyString(), any(), any(Duration.class));

        service.refreshMonth(JULY_2026);

        assertThat(service.resolve(TRADING_DAY).status()).isEqualTo(TradingDayStatus.OPEN);
    }

    @Test
    void weekendIsClosedEvenWithoutASnapshot() {
        assertThat(service.resolve(LocalDate.of(2026, 7, 11)).status())
                .isEqualTo(TradingDayStatus.CLOSED);
    }

    @Test
    void rejectsAnIncompleteFreshSnapshot() {
        TradingCalendarSnapshot incomplete = new TradingCalendarSnapshot(
                JULY_2026,
                List.of(new TradingCalendarDay(
                        TRADING_DAY, TradingDayStatus.OPEN, null)));
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(DataResult.success(incomplete, "calendar:szse", 5));

        service.refreshMonth(JULY_2026);

        assertThat(service.resolve(TRADING_DAY).status()).isEqualTo(TradingDayStatus.UNKNOWN);
    }

    @Test
    void redisReadFailureLeavesTheDecisionUnknown() {
        doThrow(new IllegalStateException("redis unavailable"))
                .when(valueOperations)
                .get("market:calendar:cn-a:2026-07");

        service.loadMonthFromRedis(JULY_2026);

        assertThat(service.resolve(TRADING_DAY).status()).isEqualTo(TradingDayStatus.UNKNOWN);
    }

    @Test
    void successfulRefreshRecoversTheKnownStatusGauge() {
        assertThat(service.resolve(TRADING_DAY).status()).isEqualTo(TradingDayStatus.UNKNOWN);
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(DataResult.success(snapshot(TradingDayStatus.OPEN), "calendar:szse", 5));

        service.refreshMonth(JULY_2026);
        assertThat(service.resolve(TRADING_DAY).status()).isEqualTo(TradingDayStatus.OPEN);

        assertThat(meterRegistry.get("agentinvest.market.calendar.current_day_known")
                .gauge().value()).isEqualTo(1D);
    }

    @Test
    void initializeLoadsAndRefreshesCurrentAndNextMonth() {
        YearMonth august = JULY_2026.plusMonths(1);
        when(valueOperations.get("market:calendar:cn-a:2026-07")).thenReturn(null);
        when(valueOperations.get("market:calendar:cn-a:2026-08")).thenReturn(null);
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(DataResult.failure("calendar:all", "unavailable", 5));
        when(aStockDataClient.getTradingCalendar(august))
                .thenReturn(DataResult.failure("calendar:all", "unavailable", 5));

        service.initialize();

        verify(aStockDataClient).getTradingCalendar(JULY_2026);
        verify(aStockDataClient).getTradingCalendar(august);
    }

    @Test
    void recoveryRetriesOnlyWhenTheCurrentMonthIsMissing() {
        when(valueOperations.get("market:calendar:cn-a:2026-07")).thenReturn(null);
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(DataResult.failure("calendar:all", "unavailable", 5));

        service.recoverMissingCurrentMonth();

        verify(aStockDataClient).getTradingCalendar(JULY_2026);
    }

    @Test
    void recoverySkipsRemoteCallsAfterTheCurrentMonthIsLoaded() {
        when(aStockDataClient.getTradingCalendar(JULY_2026))
                .thenReturn(DataResult.success(snapshot(TradingDayStatus.OPEN), "calendar:szse", 5));
        service.refreshMonth(JULY_2026);

        service.recoverMissingCurrentMonth();

        verify(aStockDataClient, times(1)).getTradingCalendar(JULY_2026);
    }

    @Test
    void scheduledRefreshMethodsRunAsynchronously() throws NoSuchMethodException {
        assertThat(TradingCalendarCacheService.class
                .getDeclaredMethod("refreshCurrentAndNextMonth")
                .isAnnotationPresent(Async.class)).isTrue();
        assertThat(TradingCalendarCacheService.class
                .getDeclaredMethod("recoverMissingCurrentMonth")
                .isAnnotationPresent(Async.class)).isTrue();
    }

    @Test
    void concurrentRecoverySkipsWhileScheduledRefreshIsInProgress() throws Exception {
        CountDownLatch refreshEntered = new CountDownLatch(1);
        CountDownLatch releaseRefresh = new CountDownLatch(1);
        AtomicInteger currentMonthCalls = new AtomicInteger();
        when(aStockDataClient.getTradingCalendar(JULY_2026)).thenAnswer(ignored -> {
            currentMonthCalls.incrementAndGet();
            refreshEntered.countDown();
            releaseRefresh.await(2, TimeUnit.SECONDS);
            return DataResult.failure("calendar:all", "unavailable", 5);
        });

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> scheduledRefresh = executor.submit(service::refreshCurrentAndNextMonth);
            assertThat(refreshEntered.await(1, TimeUnit.SECONDS)).isTrue();
            Future<?> recoveryRefresh = executor.submit(service::recoverMissingCurrentMonth);

            try {
                assertThatCode(() -> recoveryRefresh.get(1, TimeUnit.SECONDS))
                        .doesNotThrowAnyException();
            } finally {
                releaseRefresh.countDown();
            }
            scheduledRefresh.get(1, TimeUnit.SECONDS);
        }

        assertThat(currentMonthCalls).hasValue(1);
    }

    @Test
    void cacheEnvelopeRoundTripsThroughTheConfiguredJsonSerializer() {
        TradingCalendarCacheEnvelope envelope = new TradingCalendarCacheEnvelope(
                1,
                snapshot(TradingDayStatus.OPEN),
                "calendar:szse",
                Instant.parse("2026-07-01T00:00:00Z"));
        RedisSerializer<Object> serializer = RedisSerializer.json();

        Object decoded = serializer.deserialize(serializer.serialize(envelope));

        assertThat(decoded).isInstanceOf(TradingCalendarCacheEnvelope.class);
        TradingCalendarCacheEnvelope restored = (TradingCalendarCacheEnvelope) decoded;
        assertThat(restored.snapshot().month()).isEqualTo(JULY_2026);
        assertThat(restored.snapshot().days()).hasSize(JULY_2026.lengthOfMonth());
    }

    private TradingCalendarSnapshot snapshot(TradingDayStatus targetStatus) {
        List<TradingCalendarDay> days = JULY_2026.atDay(1)
                .datesUntil(JULY_2026.atEndOfMonth().plusDays(1))
                .map(date -> new TradingCalendarDay(
                        date,
                        date.equals(TRADING_DAY) ? targetStatus : defaultStatus(date),
                        null))
                .toList();
        return new TradingCalendarSnapshot(JULY_2026, days);
    }

    private TradingDayStatus defaultStatus(LocalDate date) {
        return date.getDayOfWeek().getValue() >= 6
                ? TradingDayStatus.CLOSED
                : TradingDayStatus.OPEN;
    }
}
