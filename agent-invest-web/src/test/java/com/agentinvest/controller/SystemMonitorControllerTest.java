package com.agentinvest.controller;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.monitor.InfrastructureMonitorService;
import com.agentinvest.monitor.MonitorSnapshotLimiter;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SystemMonitorControllerTest {
    @Test
    void deniesNonAdministratorBeforeReadingSnapshot() {
        var service = mock(InfrastructureMonitorService.class);
        var limiter = mock(MonitorSnapshotLimiter.class);
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::requireAdmin).thenThrow(new BusinessException(ResultCode.FORBIDDEN));
            assertThrows(BusinessException.class, () -> new SystemMonitorController(service, limiter, mock(com.agentinvest.monitor.RuntimeMonitorService.class)).overview());
            stp.verify(StpUtils::requireLogin);
            verifyNoInteractions(service, limiter);
        }
    }
    @Test
    void snapshotReadIsNoStoreAndDoesNotTriggerProbe() {
        var service = mock(InfrastructureMonitorService.class);
        var limiter = mock(MonitorSnapshotLimiter.class);
        when(service.snapshot()).thenReturn(new InfrastructureMonitorService.Snapshot("test", "boot",
                Instant.EPOCH, Instant.EPOCH, 30, List.of()));
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(1L);
            var response = new SystemMonitorController(service, limiter, mock(com.agentinvest.monitor.RuntimeMonitorService.class)).overview();
            assertEquals("no-store", response.getHeaders().getCacheControl());
            assertEquals("boot", response.getBody().getData().bootId());
            stp.verify(StpUtils::requireLogin); stp.verify(StpUtils::requireAdmin);
            verify(service).snapshot(); verifyNoMoreInteractions(service);
            verify(limiter).admit(1L);
        }
    }
    @Test
    void httpContractSerializesWindowCountsAndUnknownMetricsWithoutExternalIo() throws Exception {
        var infrastructure = mock(InfrastructureMonitorService.class);
        var limiter = mock(MonitorSnapshotLimiter.class);
        var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var observations = new com.agentinvest.common.monitor.RuntimeObservations(meters, 15, 20);
        observations.record(com.agentinvest.common.monitor.RuntimeObservations.Signal.MODEL,
                com.agentinvest.common.monitor.RuntimeObservations.Outcome.TIMEOUT, 5000, 2, null);
        var calendar = mock(com.agentinvest.market.calendar.TradingCalendarCacheService.class);
        when(calendar.resolveLocal(any())).thenReturn(new com.agentinvest.market.calendar.TradingDayDecision(
                com.stock.crawler.model.TradingDayStatus.UNKNOWN, "unavailable", null));
        var runtime = new com.agentinvest.monitor.RuntimeMonitorService(observations, meters, calendar, List.of());
        runtime.sampleResources();
        when(infrastructure.snapshot()).thenReturn(new InfrastructureMonitorService.Snapshot("test", "boot",
                Instant.EPOCH, Instant.now(), 30, List.of()));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                new SystemMonitorController(infrastructure, limiter, runtime)).build();
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(1L);
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/system/monitor/overview"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control", "no-store"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.runtime.windowMinutes").value(15))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.runtime.signals[?(@.id == 'MODEL')].counts.TIMEOUT").value(org.hamcrest.Matchers.contains(1)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.runtime.signals[?(@.id == 'MODEL')].retries").value(org.hamcrest.Matchers.contains(2)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.runtime.resources[0].measurements[?(@.id == 'process.cpu.usage')].value").value(org.hamcrest.Matchers.contains(org.hamcrest.Matchers.nullValue())));
            verify(calendar, never()).resolve(any());
        }
    }

}
