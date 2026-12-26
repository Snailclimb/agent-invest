package com.agentinvest.common.monitor;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.concurrent.*;
import static com.agentinvest.common.monitor.RuntimeObservations.*;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeObservationsTest {
    private final MutableClock clock = new MutableClock();
    private final RuntimeObservations observations = new RuntimeObservations(new SimpleMeterRegistry(), 15, 20, clock);
    private Snapshot signal() { return observations.snapshot().stream().filter(s -> s.id().equals("KLINE")).findFirst().orElseThrow(); }

    @Test void noObservationIsUnknownAndExcludedOutcomesDoNotImproveSuccessRate() {
        assertEquals("UNKNOWN", signal().status());
        assertNull(signal().successRate());
        observations.record(Signal.KLINE, Outcome.SUCCESS, 80);
        observations.record(Signal.KLINE, Outcome.STALE, 80);
        observations.record(Signal.KLINE, Outcome.REJECTED, 80);
        observations.record(Signal.KLINE, Outcome.SKIPPED, 80);
        observations.record(Signal.KLINE, Outcome.CANCELLED, 80);
        assertEquals(50.0, signal().successRate());
        assertNull(signal().p95UpperMs());
    }
    @Test void histogramUsesOnlySuccessfulTimedSamplesAndExpiresBuckets() {
        for (int i = 0; i < 19; i++) observations.record(Signal.KLINE, Outcome.SUCCESS, 80);
        observations.record(Signal.KLINE, Outcome.SUCCESS, -1);
        observations.record(Signal.KLINE, Outcome.FAILED, 10000);
        assertNull(signal().p95UpperMs());
        observations.record(Signal.KLINE, Outcome.EMPTY, 200);
        assertEquals(100, signal().p95UpperMs());
        clock.now = clock.now.plusSeconds(15 * 60);
        assertNull(signal().successRate());
        assertNull(signal().p95UpperMs());
        assertEquals("UNKNOWN", signal().status());
        assertNotNull(signal().lastSuccessAt());
        observations.record(Signal.KLINE, Outcome.SUCCESS, 20);
        assertEquals(1, signal().counts().get(Outcome.SUCCESS));
    }
    @Test void concurrentCompletionIsCountedOnceAndBusyStateClears() throws Exception {
        var ticket = observations.start(Signal.KLINE);
        assertEquals(1, signal().active());
        assertNotNull(signal().activeSince());
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new java.util.ArrayList<Future<?>>();
            for (int i = 0; i < 100; i++) tasks.add(pool.submit(() -> ticket.finish(Outcome.SUCCESS)));
            for (var task : tasks) task.get(3, TimeUnit.SECONDS);
        }
        assertEquals(1, signal().counts().get(Outcome.SUCCESS));
        assertEquals(0, signal().active());
        assertNull(signal().activeSince());
    }
    @Test void sourceTagsAreFixedAndDoNotExposeUnknownNames() {
        assertEquals(Signal.KLINE_OTHER, source("kline", "secret-private-url"));
        assertEquals(Signal.QUOTE_EASTMONEY, source("quote", "EastMoneyIndex"));
        assertEquals(Signal.NEWS_CLS, source("news", "CLS"));
    }
    @Test void telemetryFailureDoesNotBreakOperation() {
        var registry = org.mockito.Mockito.mock(io.micrometer.core.instrument.MeterRegistry.class);
        var monitor = new RuntimeObservations(registry, 15, 20, clock);
        assertDoesNotThrow(() -> monitor.record(Signal.MODEL, Outcome.TIMEOUT, 100, 2, null));
        var model = monitor.snapshot().stream().filter(s -> s.id().equals("MODEL")).findFirst().orElseThrow();
        assertEquals(2, model.retries());
        assertEquals(1, model.counts().get(Outcome.TIMEOUT));
    }
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-10-05T08:00:00Z");
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
}
