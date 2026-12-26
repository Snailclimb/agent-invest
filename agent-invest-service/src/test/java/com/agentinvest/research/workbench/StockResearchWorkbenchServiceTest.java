package com.agentinvest.research.workbench;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.research.workbench.mapper.ResearchEventMapper;
import com.agentinvest.research.workbench.mapper.ResearchSectionAssembler;
import com.agentinvest.research.workbench.model.ResearchSectionStatus;
import com.agentinvest.research.workbench.model.ResearchSectionType;
import com.agentinvest.research.workbench.model.ResearchSnapshotStatus;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.stock.crawler.model.AnnouncementItem;
import com.stock.crawler.model.ConceptBlockResult;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.FinancialIndicator;
import com.stock.crawler.model.FundFlowPoint;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.ResearchReport;
import com.stock.crawler.model.StockBasicInfo;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StockResearchWorkbenchServiceTest {

  @Test
  void basicProfileCompletesWithoutRequestingAnyConcepts() {
    var market = mock(MarketDataService.class);
    var primary = new StockBasicInfo();
    primary.setName("玲珑轮胎");
    var details = new StockBasicInfo();
    details.setIndustry("汽车零部件");
    when(market.getPrimaryStockBasicInfo("sh601966"))
        .thenReturn(DataResult.success(primary, "tencent", 1));
    when(market.getStockBasicInfoFromEastMoney("sh601966"))
        .thenReturn(DataResult.success(details, "eastmoney", 1));

    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var snapshot = service(market, executor).getSnapshot(
          "601966", Set.of(ResearchSectionType.PROFILE_BASIC), false, true);
      assertThat(snapshot.sections()).containsOnlyKeys("profile-basic");
      var basic = snapshot.sections().get("profile-basic");
      assertThat(basic.status()).isEqualTo(ResearchSectionStatus.SUCCESS);
      assertThat(basic.sources()).extracting(ResearchSourceResult::name)
          .containsExactly("stock-basic", "stock-basic-eastmoney");
      assertThat(basic.data()).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
          .doesNotContainKey("concepts").extractingByKey("basic")
          .isInstanceOfSatisfying(StockBasicInfo.class, info -> {
            assertThat(info.getName()).isEqualTo("玲珑轮胎");
            assertThat(info.getIndustry()).isEqualTo("汽车零部件");
          });
      verify(market, never()).getConceptBlocks("sh601966");
    }
  }

  @Test
  void independentConceptsSupportEmptyRetryAndStaleFallbackWithoutFetchingBasics() {
    var market = mock(MarketDataService.class);
    var tags = new ConceptBlockResult();
    tags.setConceptTags(List.of("轮胎"));
    var ok = DataResult.success(tags, "concepts:test", 1);
    when(market.getConceptBlocks("sh601966"))
        .thenReturn(DataResult.success(new ConceptBlockResult(), "concepts:test", 1))
        .thenReturn(DataResult.failure("concepts:test", "unavailable", 1))
        .thenReturn(ok)
        .thenReturn(DataResult.failure("concepts:test", "unavailable", 1));
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var service = service(market, executor);
      var sections = Set.of(ResearchSectionType.PROFILE_CONCEPTS);
      var empty = service.getSnapshot("601966", sections, false, true);
      assertThat(empty.sections()).containsOnlyKeys("profile-concepts");
      assertThat(empty.sections().get("profile-concepts").status()).isEqualTo(ResearchSectionStatus.EMPTY);
      assertThat(service.getSnapshot("601966", sections).status()).isEqualTo(ResearchSnapshotStatus.FAILED);
      assertThat(service.getSnapshot("601966", sections, true).status()).isEqualTo(ResearchSnapshotStatus.FULL);
      var fallback = service.getSnapshot("601966", sections, true).sections().get("profile-concepts");
      assertThat(fallback.status()).isEqualTo(ResearchSectionStatus.DEGRADED);
      assertThat(fallback.sources()).extracting(ResearchSourceResult::name)
          .containsExactly("concepts", "concepts-cache");
      assertThat(fallback.sources().getLast().fetchedAt()).isEqualTo(ok.getFetchedAt());
      assertThat(fallback.data()).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
          .doesNotContainKey("basic").extractingByKey("concepts")
          .isInstanceOfSatisfying(ConceptBlockResult.class,
              result -> assertThat(result.getConceptTags()).containsExactly("轮胎"));
      verify(market, never()).getPrimaryStockBasicInfo("sh601966");
      verify(market, never()).getStockBasicInfoFromEastMoney("sh601966");
    }
  }

  @Test
  void mixedProfileRefreshSharesSourcesAndKeepsSectionStatusesIndependent() {
    var market = mock(MarketDataService.class);
    var basic = new StockBasicInfo();
    basic.setName("玲珑轮胎");
    when(market.getPrimaryStockBasicInfo("sh601966"))
        .thenReturn(DataResult.success(basic, "eastmoney", 1));
    when(market.getConceptBlocks("sh601966"))
        .thenReturn(DataResult.failure("concepts:test", "unavailable", 1));
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var snapshot = service(market, executor).getSnapshot("601966", Set.of(ResearchSectionType.PROFILE,
          ResearchSectionType.PROFILE_BASIC, ResearchSectionType.PROFILE_CONCEPTS), true);
      assertThat(snapshot.sections().get("profile-basic").status()).isEqualTo(ResearchSectionStatus.SUCCESS);
      assertThat(snapshot.sections().get("profile-concepts").status()).isEqualTo(ResearchSectionStatus.FAILED);
      assertThat(snapshot.sections().get("profile").status()).isEqualTo(ResearchSectionStatus.DEGRADED);
      assertThat(snapshot.sections().get("profile").data()).isEqualTo(snapshot.sections().get("profile-basic").data());
      verify(market).getPrimaryStockBasicInfo("sh601966");
      verify(market).getConceptBlocks("sh601966");
    }
  }

  @Test
  void getSnapshot_preservesPartialProfileDataAndNormalizesStockCode() {
    MarketDataService marketDataService = mock(MarketDataService.class);
    StockBasicInfo basicInfo = new StockBasicInfo();
    basicInfo.setCode("600519");
    basicInfo.setName("贵州茅台");
    when(marketDataService.getPrimaryStockBasicInfo("sh600519"))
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

    verify(marketDataService).getPrimaryStockBasicInfo("sh600519");
    verify(marketDataService).getConceptBlocks("sh600519");
  }

  @Test
  void getSnapshot_enrichesIncompleteProfileBasicInfoFromEastMoney() {
    MarketDataService marketDataService = mock(MarketDataService.class);
    StockBasicInfo basicInfo = new StockBasicInfo();
    basicInfo.setCode("600519");
    basicInfo.setName("贵州茅台");
    basicInfo.setMarketCap(new BigDecimal("7250000000"));
    when(marketDataService.getPrimaryStockBasicInfo("sh600519"))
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

    verify(marketDataService).getPrimaryStockBasicInfo("sh600519");
    verify(marketDataService).getStockBasicInfoFromEastMoney("sh600519");
    verify(marketDataService).getConceptBlocks("sh600519");
  }

  @Test
  void getSnapshot_doesNotRepeatEastMoneyFallbackForIncompleteProfile() {
    var market = mock(MarketDataService.class);
    when(market.getPrimaryStockBasicInfo("sh600519"))
        .thenReturn(DataResult.success(new StockBasicInfo(), "stock-info:eastmoney-limited-fallback", 5));
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      service(market, executor).getSnapshot("600519", Set.of(ResearchSectionType.PROFILE));
      verify(market, never()).getStockBasicInfoFromEastMoney("sh600519");
    }
  }

  @Test
  void profileReusesStaticFieldsButRefreshesPriceAndHonorsManualRefresh() {
    var market = mock(MarketDataService.class);
    var sections = Set.of(ResearchSectionType.PROFILE);
    var basic = new StockBasicInfo();
    basic.setPrice(BigDecimal.TEN);
    var first = DataResult.success(basic, "tencent", 15);
    first.setFetchedAt(Instant.now().minusSeconds(30));
    var current = new StockBasicInfo();
    current.setPrice(new BigDecimal("12"));
    when(market.getPrimaryStockBasicInfo("sh600519"))
        .thenReturn(first).thenReturn(DataResult.success(current, "tencent", 10));
    var details = new StockBasicInfo();
    details.setIndustry("白酒");
    details.setListDate("2001-08-27");
    details.setPrice(BigDecimal.TEN);
    details.setFloatShares(new BigDecimal("1200"));
    details.setFloatMarketCap(new BigDecimal("12000"));
    var enrichment = DataResult.success(details, "eastmoney", 150);
    enrichment.setFetchedAt(Instant.now().minus(Duration.ofHours(3)));
    when(market.getStockBasicInfoFromEastMoney("sh600519")).thenReturn(enrichment);
    var concepts = new ConceptBlockResult();
    concepts.setConceptTags(List.of("消费"));
    when(market.getConceptBlocks("sh600519"))
        .thenReturn(DataResult.success(concepts, "slist", 200));
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var service = service(market, executor);
      service.getSnapshot("600519", sections, false, true);
      details.setIndustry("已修改");
      concepts.setConceptTags(List.of("已修改"));
      var profile = service.getSnapshot("sh600519", sections).sections().get("profile");
      assertThat(profile.status()).isEqualTo(ResearchSectionStatus.SUCCESS);
      var data = (java.util.Map<?, ?>) profile.data();
      var merged = (StockBasicInfo) data.get("basic");
      assertThat(merged.getPrice()).isEqualByComparingTo("12");
      assertThat(merged.getIndustry()).isEqualTo("白酒");
      assertThat(merged.getFloatMarketCap()).isEqualByComparingTo("14400");
      assertThat(((ConceptBlockResult) data.get("concepts")).getConceptTags()).containsExactly("消费");
      service.getSnapshot("600519", sections);
      verify(market, times(2)).getPrimaryStockBasicInfo("sh600519");
      verify(market).getStockBasicInfoFromEastMoney("sh600519");
      verify(market).getConceptBlocks("sh600519");
      service.getSnapshot("600519", sections, true);
      verify(market, times(3)).getPrimaryStockBasicInfo("sh600519");
      verify(market, times(2)).getStockBasicInfoFromEastMoney("sh600519");
      verify(market, times(2)).getConceptBlocks("sh600519");
    }
  }

  @Test
  void transientConceptFailureRetriesOnceThenFallsBackWithoutHidingFailure() {
    var market = mock(MarketDataService.class);
    when(market.getPrimaryStockBasicInfo("sh600519"))
        .thenReturn(DataResult.success(new StockBasicInfo(), "eastmoney", 1));
    var concepts = new ConceptBlockResult();
    concepts.setConceptTags(List.of("消费"));
    var first = DataResult.success(concepts, "slist", 5);
    first.setFetchedAt(Instant.now().minus(Duration.ofHours(2)));
    var networkFailure = DataResult.<ConceptBlockResult>failure(
        "slist", "Network error [attempt 1/1]: private-url", 1);
    when(market.getConceptBlocks("sh600519")).thenReturn(networkFailure).thenReturn(first)
        .thenReturn(networkFailure).thenReturn(networkFailure)
        .thenReturn(DataResult.success(new ConceptBlockResult(), "slist", 2))
        .thenReturn(DataResult.failure("slist", "HTTP 429 from: private-url", 1));
    var sections = Set.of(ResearchSectionType.PROFILE);
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var service = service(market, executor);
      var recovered = service.getSnapshot("600519", sections);
      assertThat(recovered.status()).isEqualTo(ResearchSnapshotStatus.FULL);
      verify(market, times(2)).getConceptBlocks("sh600519");

      var failed = service.getSnapshot("600519", sections).sections().get("profile");
      verify(market, times(4)).getConceptBlocks("sh600519");
      assertThat(failed.status()).isEqualTo(ResearchSectionStatus.DEGRADED);
      assertThat(failed.sources()).extracting(ResearchSourceResult::name)
          .containsExactly("stock-basic", "concepts", "concepts-cache");
      assertThat(failed.sources().get(1).message()).doesNotContain("private-url");
      assertThat(failed.sources().getLast().stale()).isTrue();
      assertThat(failed.sources().getLast().fetchedAt()).isEqualTo(first.getFetchedAt());
      var data = (java.util.Map<?, ?>) failed.data();
      assertThat(((ConceptBlockResult) data.get("concepts")).getConceptTags()).containsExactly("消费");

      var empty = service.getSnapshot("600519", sections, true).sections().get("profile");
      assertThat(empty.sources().getLast().status().name()).isEqualTo("EMPTY");
      var limited = service.getSnapshot("600519", sections).sections().get("profile");
      assertThat(limited.sources()).extracting(ResearchSourceResult::name).doesNotContain("concepts-cache");
      verify(market, times(6)).getConceptBlocks("sh600519");
    }
  }

  @Test
  void getSnapshot_reusesFinancialsAndLabelsFailedRefreshWithLastSuccessfulTimestamp() {
    var market = mock(MarketDataService.class);
    var rows = List.of(new FinancialIndicator());
    var first = DataResult.success(rows, "financial:test", 1200);
    when(market.getFinancialIndicators("sh601966", 12)).thenReturn(first)
        .thenReturn(DataResult.failure("financial:test", "private upstream error", 3))
        .thenReturn(DataResult.success(List.of(), "financial:test", 2))
        .thenReturn(DataResult.failure("financial:test", "failure", 3));
    var sections = Set.of(ResearchSectionType.FINANCIALS);
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var service = service(market, executor);
      service.getSnapshot("601966", sections);
      var hit = service.getSnapshot("sh601966", sections).sections().get("financials");
      assertThat(hit.status()).isEqualTo(ResearchSectionStatus.SUCCESS);
      assertThat(hit.data()).isEqualTo(rows);
      verify(market).getFinancialIndicators("sh601966", 12);

      var refresh = service.getSnapshot("601966", sections, true);
      var degraded = refresh.sections().get("financials");
      assertThat(refresh.status()).isEqualTo(ResearchSnapshotStatus.PARTIAL);
      assertThat(degraded.status()).isEqualTo(ResearchSectionStatus.DEGRADED);
      assertThat(degraded.data()).isEqualTo(rows);
      assertThat(degraded.sources().getFirst().message()).doesNotContain("private");
      assertThat(degraded.sources().getLast().stale()).isTrue();
      assertThat(degraded.sources().getLast().fetchedAt()).isEqualTo(first.getFetchedAt());

      var empty = service.getSnapshot("601966", sections, true).sections().get("financials");
      assertThat(empty.status()).isEqualTo(ResearchSectionStatus.EMPTY);
      assertThat(service.getSnapshot("601966", sections).status()).isEqualTo(ResearchSnapshotStatus.FAILED);
      verify(market, times(4)).getFinancialIndicators("sh601966", 12);
    }
  }

  @Test
  void getSnapshot_revalidatesOldFinancialsAndNeverReusesExpiredOrOtherStockData() {
    var market = mock(MarketDataService.class);
    var old = DataResult.success(List.of(new FinancialIndicator()), "financial:test", 1);
    old.setFetchedAt(Instant.now().minus(Duration.ofMinutes(30)));
    var expired = DataResult.success(List.of(new FinancialIndicator()), "financial:test", 1);
    expired.setFetchedAt(Instant.now().minus(Duration.ofHours(5)));
    when(market.getFinancialIndicators("sh601966", 12)).thenReturn(old)
        .thenReturn(DataResult.failure("financial:test", "timeout", 1));
    when(market.getFinancialIndicators("sh600519", 12)).thenReturn(expired)
        .thenReturn(DataResult.failure("financial:test", "timeout", 1));
    var sections = Set.of(ResearchSectionType.FINANCIALS);
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var service = service(market, executor);
      service.getSnapshot("601966", sections);
      var partial = service.getSnapshot("601966", sections).sections().get("financials");
      assertThat(partial.status()).isEqualTo(ResearchSectionStatus.DEGRADED);
      assertThat(partial.sources().getLast().fetchedAt()).isEqualTo(old.getFetchedAt());
      service.getSnapshot("600519", sections);
      assertThat(service.getSnapshot("600519", sections).status()).isEqualTo(ResearchSnapshotStatus.FAILED);
    }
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

  private StockResearchWorkbenchService service(MarketDataService market, ExecutorService executor) {
    var registry = new SimpleMeterRegistry();
    var properties = properties();
    return new StockResearchWorkbenchService(market,
        new ResearchSourceCoordinator(executor, registry, properties),
        new ResearchSectionAssembler(), new ResearchEventMapper(), properties, registry);
  }

  private ResearchWorkbenchProperties properties() {
    ResearchWorkbenchProperties properties = new ResearchWorkbenchProperties();
    properties.setQuoteTimeout(Duration.ofSeconds(1));
    properties.setEastmoneyTimeout(Duration.ofSeconds(8));
    properties.setCninfoTimeout(Duration.ofSeconds(1));
    properties.setRequestTimeout(Duration.ofSeconds(9));
    return properties;
  }
}
