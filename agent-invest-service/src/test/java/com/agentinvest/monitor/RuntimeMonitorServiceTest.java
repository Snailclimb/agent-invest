package com.agentinvest.monitor;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.market.calendar.TradingDayDecision;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.TradingDayStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuntimeMonitorServiceTest {
    @Test void snapshotUsesOnlyLocalCalendarAndBoundedResourceHistory() {
        var meters = new SimpleMeterRegistry();
        var calendar = mock(TradingCalendarCacheService.class);
        when(calendar.resolveLocal(any())).thenReturn(new TradingDayDecision(TradingDayStatus.UNKNOWN, "unknown", null));
        var source = mock(MarketDataSource.class);
        when(source.getName()).thenReturn("Sina");
        when(source.supportsKLinePeriod("day")).thenReturn(true);
        var service = new RuntimeMonitorService(new RuntimeObservations(meters, 15, 20), meters, calendar, List.of(source));
        assertTrue(service.snapshot().resources().isEmpty());
        for (int i = 0; i < 100; i++) service.sampleResources();
        var snapshot = service.snapshot();
        assertEquals(31, snapshot.resources().size());
        assertNull(snapshot.expectedDailyDate());
        assertTrue(snapshot.signals().stream().anyMatch(s -> s.id().equals("KLINE_SINA")));
        assertFalse(snapshot.signals().stream().anyMatch(s -> s.id().equals("QUOTE_SINA")));
        assertNull(snapshot.resources().getLast().measurements().stream().filter(m -> m.id().endsWith("stream.pending")).findFirst().orElseThrow().value());
        verify(calendar, never()).resolve(any());
        verify(source, never()).isAvailable();
    }
}
