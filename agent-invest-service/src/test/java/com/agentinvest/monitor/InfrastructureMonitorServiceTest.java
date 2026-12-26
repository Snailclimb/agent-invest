package com.agentinvest.monitor;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

class InfrastructureMonitorServiceTest {
    @Test
    void readsNeverProbeAndStalledComponentDoesNotBlockOthersOrAcceptLateSuccess() throws Exception {
        var clock = new TestClock();
        var nanos = new AtomicLong();
        var calls = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var slow = probe("postgresql", () -> {
            calls.incrementAndGet(); entered.countDown();
            try { release.await(2, TimeUnit.SECONDS); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            return ok();
        });
        try (var service = service(List.of(slow, probe("redis", InfrastructureMonitorServiceTest::ok)), clock, nanos)) {
            assertEquals("UNKNOWN", service.snapshot().components().getFirst().status());
            assertEquals(0, calls.get());
            service.tick();
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            await(() -> "UP".equals(service.snapshot().components().get(1).status()));
            nanos.set(Duration.ofSeconds(11).toNanos()); clock.advance(11);
            service.tick();
            assertEquals("TIMEOUT", service.snapshot().components().getFirst().code());
            for (int i = 0; i < 10; i++) { service.tick(); service.snapshot(); }
            assertEquals(1, calls.get());
            release.countDown();
            await(() -> !service.snapshot().components().getFirst().checking());
            assertEquals("TIMEOUT", service.snapshot().components().getFirst().code());
            assertNull(service.snapshot().components().getFirst().lastSuccessAt());
            clock.advance(31);
            assertTrue(service.snapshot().components().getFirst().stale());
        } finally { release.countDown(); }
    }

    @Test
    void failedProbeIsSanitizedAndRecoversOnNextScheduledSample() throws Exception {
        var clock = new TestClock(); var nanos = new AtomicLong(); var count = new AtomicInteger();
        try (var service = service(List.of(probe("redis", () -> {
            if (count.incrementAndGet() == 1) throw new IllegalStateException("password=secret");
            return ok();
        })), clock, nanos)) {
            service.tick(); await(() -> !service.snapshot().components().getFirst().checking());
            assertEquals("CHECK_FAILED", service.snapshot().components().getFirst().code());
            assertFalse(service.snapshot().toString().contains("secret"));
            clock.advance(6); nanos.set(Duration.ofSeconds(6).toNanos()); service.tick();
            await(() -> !service.snapshot().components().getFirst().checking());
            assertEquals("UP", service.snapshot().components().getFirst().status());
            assertNotNull(service.snapshot().components().getFirst().lastSuccessAt());
        }
    }

    private static InfrastructureMonitorService service(List<InfrastructureProbe> probes, Clock clock, AtomicLong nanos) {
        return new InfrastructureMonitorService(probes, new SimpleMeterRegistry(), Duration.ofSeconds(5),
                Duration.ofSeconds(10), Duration.ofSeconds(30), "test", clock, nanos::get, true);
    }

    @Test
    void disabledMonitorDoesNotProbeOrClaimHealth() {
        var calls = new AtomicInteger();
        try (var service = new InfrastructureMonitorService(List.of(probe("redis", () -> {
            calls.incrementAndGet(); return ok();
        })), new SimpleMeterRegistry(), Duration.ofSeconds(5), Duration.ofSeconds(10),
                Duration.ofSeconds(30), "test", new TestClock(), System::nanoTime, false)) {
            service.tick();
            assertEquals(0, calls.get());
            assertEquals("UNKNOWN", service.snapshot().components().getFirst().status());
            assertEquals("DISABLED", service.snapshot().components().getFirst().code());
        }
    }
    private static InfrastructureProbe probe(String id, Supplier<InfrastructureProbe.ProbeResult> action) {
        return new InfrastructureProbe() {
            public String id() { return id; }
            public String label() { return id; }
            public ProbeResult check() { return action.get(); }
        };
    }
    private static InfrastructureProbe.ProbeResult ok() {
        return new InfrastructureProbe.ProbeResult("UP", "OK", "test", Map.of());
    }
    private static void await(Supplier<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (!condition.get() && System.nanoTime() < end) Thread.sleep(5);
        assertTrue(condition.get());
    }
    private static class TestClock extends Clock {
        private Instant now = Instant.parse("2026-10-04T00:00:00Z");
        synchronized void advance(int seconds) { now = now.plusSeconds(seconds); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public synchronized Instant instant() { return now; }
    }
}
