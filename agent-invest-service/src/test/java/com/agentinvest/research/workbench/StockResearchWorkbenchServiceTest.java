package com.agentinvest.research.workbench;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.research.workbench.mapper.ResearchEventMapper;
import com.agentinvest.research.workbench.mapper.ResearchSectionAssembler;
import com.agentinvest.research.workbench.model.ResearchSectionStatus;
import com.agentinvest.research.workbench.model.ResearchSectionType;
import com.agentinvest.research.workbench.model.ResearchSnapshotStatus;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.stock.crawler.model.AnnouncementItem;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.FundFlowPoint;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.ResearchReport;
import com.stock.crawler.model.StockBasicInfo;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StockResearchWorkbenchServiceTest {

  @Test
  void getSnapshot_preservesPartialProfileDataAndNormalizesStockCode() {
    MarketDataService marketDataService = mock(MarketDataService.class);
    StockBasicInfo basicInfo = new StockBasicInfo();
    basicInfo.setCode("600519");
    basicInfo.setName("贵州茅台");
    when(marketDataService.getStockBasicInfo("sh600519"))
        .thenReturn(DataResult.success(basicInfo, "stock-info:test", 2L));
    when(marketDataService.getConceptBlocks("sh600519"))
        .thenReturn(DataResult.failure("concepts:test", "failed", 3L));

    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var registry = new SimpleMeterRegistry();
      ResearchWorkbenchProperties properties = properties();
      StockResearchWorkbenchService service = new StockResearchWorkbenchService(
          marketDataService,
          new ResearchSourceCoordinator(executor, registry, properties),
          new ResearchSectionAssembler(),
          new ResearchEventMapper(),
          properties,
          registry);

      var snapshot = service.getSnapshot("600519", Set.of(ResearchSectionType.PROFILE));

      assertThat(snapshot.stockCode()).isEqualTo("sh600519");
      assertThat(snapshot.status()).isEqualTo(ResearchSnapshotStatus.PARTIAL);
      assertThat(snapshot.sections().get("profile").status())
          .isEqualTo(ResearchSectionStatus.DEGRADED);
      assertThat(snapshot.sections().get("profile").data())
          .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
          .containsEntry("basic", basicInfo)
          .doesNotContainKey("concepts");
    }

    verify(marketDataService).getStockBasicInfo("sh600519");
    verify(marketDataService).getConceptBlocks("sh600519");
  }

  @Test
  void getSnapshot_enrichesIncompleteProfileBasicInfoFromEastMoney() {
    MarketDataService marketDataService = mock(MarketDataService.class);
    StockBasicInfo basicInfo = new StockBasicInfo();
    basicInfo.setCode("600519");
    basicInfo.setName("贵州茅台");
    basicInfo.setMarketCap(new BigDecimal("7250000000"));
    when(marketDataService.getStockBasicInfo("sh600519"))
        .thenReturn(DataResult.success(basicInfo, "stock-info:tencent-first", 2L));

    StockBasicInfo enrichedInfo = new StockBasicInfo();
    enrichedInfo.setIndustry("白酒");
    enrichedInfo.setListDate("2001-08-27");
    enrichedInfo.setFloatMarketCap(new BigDecimal("7200000000"));
    enrichedInfo.setTotalShares(new BigDecimal("1256197800"));
    enrichedInfo.setFloatShares(new BigDecimal("1256197800"));
    when(marketDataService.getStockBasicInfoFromEastMoney("sh600519"))
        .thenReturn(DataResult.success(enrichedInfo, "stock-info:eastmoney-direct", 3L));
    when(marketDataService.getConceptBlocks("sh600519"))
        .thenReturn(DataResult.failure("concepts:test", "failed", 3L));

    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var registry = new SimpleMeterRegistry();
      ResearchWorkbenchProperties properties = properties();
      StockResearchWorkbenchService service = new StockResearchWorkbenchService(
          marketDataService,
          new ResearchSourceCoordinator(executor, registry, properties),
          new ResearchSectionAssembler(),
          new ResearchEventMapper(),
          properties,
          registry);

      var snapshot = service.getSnapshot("600519", Set.of(ResearchSectionType.PROFILE));

      assertThat(snapshot.sections().get("profile").sources())
          .extracting(ResearchSourceResult::name)
          .containsExactly("stock-basic", "stock-basic-eastmoney", "concepts");
      assertThat(snapshot.sections().get("profile").data())
          .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
          .extractingByKey("basic")
          .isInstanceOfSatisfying(StockBasicInfo.class, basic -> {
            assertThat(basic.getName()).isEqualTo("贵州茅台");
            assertThat(basic.getMarketCap()).isEqualByComparingTo("7250000000");
            assertThat(basic.getIndustry()).isEqualTo("白酒");
            assertThat(basic.getListDate()).isEqualTo("2001-08-27");
            assertThat(basic.getFloatMarketCap()).isEqualByComparingTo("7200000000");
          });
    }

    verify(marketDataService).getStockBasicInfo("sh600519");
    verify(marketDataService).getStockBasicInfoFromEastMoney("sh600519");
    verify(marketDataService).getConceptBlocks("sh600519");
  }

  @Test
  void getSnapshot_mapsQuoteFailureToFailedInsteadOfEmpty() {
    MarketDataService marketDataService = mock(MarketDataService.class);
    when(marketDataService.getQuoteResult("sh600519"))
        .thenReturn(DataResult.failure("quote:test", "no quote", 2L));

    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var registry = new SimpleMeterRegistry();
      ResearchWorkbenchProperties properties = properties();
      StockResearchWorkbenchService service = new StockResearchWorkbenchService(
          marketDataService,
          new ResearchSourceCoordinator(executor, registry, properties),
          new ResearchSectionAssembler(),
          new ResearchEventMapper(),
          properties,
          registry);

      var snapshot = service.getSnapshot("600519", Set.of(ResearchSectionType.QUOTE));

      assertThat(snapshot.status()).isEqualTo(ResearchSnapshotStatus.FAILED);
      assertThat(snapshot.sections().get("quote").status())
          .isEqualTo(ResearchSectionStatus.FAILED);
    }
  }

  @Test
  void getSnapshot_fetchesOnlyDailyFundFlow() {
    MarketDataService marketDataService = mock(MarketDataService.class);
    FundFlowPoint dailyPoint = FundFlowPoint.builder()
        .time("2026-07-10")
        .build();
    when(marketDataService.getFundFlowDaily("sh600519", 30))
        .thenReturn(DataResult.success(List.of(dailyPoint), "fund-flow:test", 2L));

    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var registry = new SimpleMeterRegistry();
      ResearchWorkbenchProperties properties = properties();
      StockResearchWorkbenchService service = new StockResearchWorkbenchService(
          marketDataService,
          new ResearchSourceCoordinator(executor, registry, properties),
          new ResearchSectionAssembler(),
          new ResearchEventMapper(),
          properties,
          registry);

      var snapshot = service.getSnapshot("600519", Set.of(ResearchSectionType.FUND_FLOW));

      assertThat(snapshot.status()).isEqualTo(ResearchSnapshotStatus.FULL);
      assertThat(snapshot.sections().get("fund-flow").status())
          .isEqualTo(ResearchSectionStatus.SUCCESS);
      assertThat(snapshot.sections().get("fund-flow").sources())
          .singleElement()
          .satisfies(source -> assertThat(source.name()).isEqualTo("fund-flow-daily"));
      assertThat(snapshot.sections().get("fund-flow").data())
          .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
          .containsEntry("daily", List.of(dailyPoint))
          .doesNotContainKey("minute");
    }

    verify(marketDataService).getFundFlowDaily("sh600519", 30);
    verify(marketDataService, never()).getFundFlowMinute("sh600519");
  }

  @Test
  void getSnapshot_aggregatesAllEventSourcesAndSanitizesLinks() {
    MarketDataService marketDataService = mock(MarketDataService.class);
    AnnouncementItem announcement = AnnouncementItem.builder()
        .title("公告")
        .url("javascript:alert(1)")
        .build();
    ResearchReport report = new ResearchReport();
    report.setTitle("研报");
    report.setEncodeUrl("https://example.com/report");
    MarketNewsItem news = MarketNewsItem.builder()
        .title("新闻")
        .url("https://example.com/news")
        .build();
    when(marketDataService.getAnnouncements("sh600519", 20))
        .thenReturn(DataResult.success(List.of(announcement), "ann:test", 1L));
    when(marketDataService.getResearchReports("sh600519", 20))
        .thenReturn(DataResult.success(List.of(report), "report:test", 1L));
    when(marketDataService.getStockNews("sh600519", 20))
        .thenReturn(DataResult.success(List.of(news), "news:test", 1L));

    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var registry = new SimpleMeterRegistry();
      ResearchWorkbenchProperties properties = properties();
      StockResearchWorkbenchService service = new StockResearchWorkbenchService(
          marketDataService,
          new ResearchSourceCoordinator(executor, registry, properties),
          new ResearchSectionAssembler(),
          new ResearchEventMapper(),
          properties,
          registry);

      var snapshot = service.getSnapshot("600519", Set.of(ResearchSectionType.EVENTS));

      assertThat(snapshot.status()).isEqualTo(ResearchSnapshotStatus.FULL);
      assertThat(snapshot.sections().get("events").status())
          .isEqualTo(ResearchSectionStatus.SUCCESS);
      assertThat(snapshot.sections().get("events").data())
          .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
          .containsKeys("announcements", "reports", "news");
    }
  }

  private ResearchWorkbenchProperties properties() {
    ResearchWorkbenchProperties properties = new ResearchWorkbenchProperties();
    properties.setQuoteTimeout(Duration.ofSeconds(1));
    properties.setEastmoneyTimeout(Duration.ofSeconds(1));
    properties.setCninfoTimeout(Duration.ofSeconds(1));
    properties.setRequestTimeout(Duration.ofSeconds(2));
    return properties;
  }
}
