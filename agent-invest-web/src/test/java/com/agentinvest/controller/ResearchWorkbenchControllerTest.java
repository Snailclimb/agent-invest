package com.agentinvest.controller;

import com.agentinvest.common.exception.GlobalExceptionHandler;
import com.agentinvest.research.workbench.StockResearchWorkbenchService;
import com.agentinvest.research.workbench.model.ResearchSection;
import com.agentinvest.research.workbench.model.ResearchSectionStatus;
import com.agentinvest.research.workbench.model.ResearchSectionType;
import com.agentinvest.research.workbench.model.ResearchSnapshot;
import com.agentinvest.research.workbench.model.ResearchSnapshotStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ResearchWorkbenchControllerTest {

  @Test
  void snapshot_defaultsToQuoteSection() throws Exception {
    StockResearchWorkbenchService service = mock(StockResearchWorkbenchService.class);
    ResearchSnapshot snapshot = new ResearchSnapshot(
        "sh600519",
        ResearchSnapshotStatus.FULL,
        OffsetDateTime.parse("2026-07-11T10:30:00+08:00"),
        Map.of("quote", new ResearchSection(
            ResearchSectionStatus.SUCCESS, Map.of("price", 1500), List.of())));
    when(service.getSnapshot("600519", Set.of(ResearchSectionType.QUOTE), false, false)).thenReturn(snapshot);

    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.stockCode").value("sh600519"))
        .andExpect(jsonPath("$.data.status").value("FULL"))
        .andExpect(jsonPath("$.data.sections.quote.status").value("SUCCESS"));

    verify(service).getSnapshot("600519", Set.of(ResearchSectionType.QUOTE), false, false);
  }

  @Test
  void snapshot_passesExplicitRefreshToWorkbench() throws Exception {
    StockResearchWorkbenchService service = mock(StockResearchWorkbenchService.class);
    when(service.getSnapshot("600519", Set.of(ResearchSectionType.FINANCIALS), true, false))
        .thenReturn(new ResearchSnapshot(
            "sh600519", ResearchSnapshotStatus.FULL, OffsetDateTime.now(), Map.of()));

    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot")
            .param("sections", "financials").param("refresh", "true"))
        .andExpect(status().isOk());
    verify(service).getSnapshot("600519", Set.of(ResearchSectionType.FINANCIALS), true, false);
  }

  @Test
  void snapshot_passesOverviewBackgroundFlag() throws Exception {
    StockResearchWorkbenchService service = mock(StockResearchWorkbenchService.class);
    when(service.getSnapshot("600519", Set.of(ResearchSectionType.PROFILE), false, true))
        .thenReturn(new ResearchSnapshot(
            "sh600519", ResearchSnapshotStatus.FULL, OffsetDateTime.now(), Map.of()));

    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot")
            .param("sections", "profile").param("background", "true"))
        .andExpect(status().isOk());
    verify(service).getSnapshot("600519", Set.of(ResearchSectionType.PROFILE), false, true);
  }

  @Test
  void snapshot_rejectsUnknownSectionWithHttp400() throws Exception {
    StockResearchWorkbenchService service = mock(StockResearchWorkbenchService.class);

    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot")
            .param("sections", "quote,unknown"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(400));
  }

  @Test
  void snapshot_rejectsInvalidStockCodeWithHttp400() throws Exception {
    StockResearchWorkbenchService service = mock(StockResearchWorkbenchService.class);

    mockMvc(service).perform(get("/api/market/stocks/not-a-stock/research-snapshot"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(400));
  }

  @Test
  void snapshot_acceptsEmptyDuplicateUppercaseAndAllSections() throws Exception {
    StockResearchWorkbenchService service = mock(StockResearchWorkbenchService.class);
    ResearchSnapshot snapshot = new ResearchSnapshot(
        "sh600519", ResearchSnapshotStatus.FULL, OffsetDateTime.now(), Map.of());
    Set<ResearchSectionType> legacy = Set.of(ResearchSectionType.QUOTE, ResearchSectionType.PROFILE,
        ResearchSectionType.FINANCIALS, ResearchSectionType.FUND_FLOW, ResearchSectionType.OWNERSHIP,
        ResearchSectionType.EVENTS);
    Set<ResearchSectionType> allSections = Set.of(ResearchSectionType.values());
    when(service.getSnapshot("600519", legacy, false, false)).thenReturn(snapshot);
    when(service.getSnapshot("600519", Set.of(ResearchSectionType.QUOTE), false, false)).thenReturn(snapshot);
    when(service.getSnapshot("600519", allSections, false, false)).thenReturn(snapshot);

    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot")
            .param("sections", " "))
        .andExpect(status().isOk());
    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot")
            .param("sections", "QUOTE,quote"))
        .andExpect(status().isOk());
    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot")
            .param("sections", "quote,profile,financials,fund-flow,ownership,events"))
        .andExpect(status().isOk());
    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot")
            .param("sections", "quote,profile,profile-basic,PROFILE-CONCEPTS,financials,fund-flow,ownership,events"))
        .andExpect(status().isOk());
    verify(service).getSnapshot("600519", legacy, false, false);
    verify(service).getSnapshot("600519", allSections, false, false);
  }

  @Test
  void snapshot_masksUnexpectedServiceFailure() throws Exception {
    StockResearchWorkbenchService service = mock(StockResearchWorkbenchService.class);
    when(service.getSnapshot("600519", Set.of(ResearchSectionType.QUOTE), false, false))
        .thenThrow(new RuntimeException("upstream host secret.example response body"));

    mockMvc(service).perform(get("/api/market/stocks/600519/research-snapshot"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("系统繁忙，请稍后重试"));
  }

  private MockMvc mockMvc(StockResearchWorkbenchService service) {
    return MockMvcBuilders.standaloneSetup(new ResearchWorkbenchController(service))
        .setControllerAdvice(new GlobalExceptionHandler())
        .build();
  }
}
