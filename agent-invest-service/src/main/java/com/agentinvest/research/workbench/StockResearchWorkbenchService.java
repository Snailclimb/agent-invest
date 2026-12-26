package com.agentinvest.research.workbench;

import com.agentinvest.common.util.StockCodeValidator;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.research.workbench.mapper.ResearchSectionAssembler;
import com.agentinvest.research.workbench.mapper.ResearchEventMapper;
import com.agentinvest.research.workbench.model.ResearchFailureType;
import com.agentinvest.research.workbench.model.ResearchSection;
import com.agentinvest.research.workbench.model.ResearchSectionStatus;
import com.agentinvest.research.workbench.model.ResearchSectionType;
import com.agentinvest.research.workbench.model.ResearchSnapshot;
import com.agentinvest.research.workbench.model.ResearchSnapshotStatus;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.model.StockBasicInfo;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.function.SingletonSupplier;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

/** 聚合个股研究工作台各分区数据。 */
@Service
@RequiredArgsConstructor
public class StockResearchWorkbenchService {

  private static final String REQUEST_TIMEOUT_MESSAGE = "工作台聚合请求超过等待时间";

  private final MarketDataService marketDataService;
  private final ResearchSourceCoordinator sourceCoordinator;
  private final ResearchSectionAssembler sectionAssembler;
  private final ResearchEventMapper eventMapper;
  private final ResearchWorkbenchProperties properties;
  private final MeterRegistry meterRegistry;

  public ResearchSnapshot getSnapshot(String stockCode, Set<ResearchSectionType> requestedSections) {
    return getSnapshot(stockCode, requestedSections, false);
  }

  public ResearchSnapshot getSnapshot(
      String stockCode, Set<ResearchSectionType> requestedSections, boolean refresh) {
    return getSnapshot(stockCode, requestedSections, refresh, false);
  }

  public ResearchSnapshot getSnapshot(
      String stockCode, Set<ResearchSectionType> requestedSections, boolean refresh, boolean background) {
    String normalizedCode = StockCodeValidator.validate(stockCode);
    Set<ResearchSectionType> sections = requestedSections == null || requestedSections.isEmpty()
        ? Set.of(ResearchSectionType.QUOTE)
        : requestedSections;
    var futures = fetchSections(normalizedCode, sections, refresh, background);
    awaitRequestDeadline(futures);

    Map<String, ResearchSection> results = new LinkedHashMap<>();
    futures.forEach((type, future) -> results.put(type.apiValue(), resolveFuture(type, future)));
    ResearchSnapshotStatus status = resolveSnapshotStatus(results.values());
    meterRegistry.counter(
        "agentinvest.stock.research.requests",
        "result", status.name()).increment();
    return new ResearchSnapshot(normalizedCode, status, OffsetDateTime.now(), Map.copyOf(results));
  }

  private Map<ResearchSectionType, CompletableFuture<ResearchSection>> fetchSections(
      String stockCode, Set<ResearchSectionType> sections, boolean refresh, boolean background) {
    // 按需启动。旧版完整画像和独立分区在同一快照中复用相同任务，强制刷新时也只查一次。
    var basic = SingletonSupplier.of(() -> fetchProfileBasic(stockCode, refresh, background));
    var concepts = SingletonSupplier.of(() -> fetchProfileConcepts(stockCode, refresh, background));
    Map<ResearchSectionType, CompletableFuture<ResearchSection>> futures = new LinkedHashMap<>();
    for (ResearchSectionType section : sections) {
      futures.put(section, switch (section) {
        case QUOTE -> fetchQuote(stockCode);
        case PROFILE -> basic.obtain().thenCombine(concepts.obtain(), this::assembleProfile);
        case PROFILE_BASIC -> basic.obtain().thenApply(this::assembleProfile);
        case PROFILE_CONCEPTS -> concepts.obtain().thenApply(this::assembleProfile);
        case FINANCIALS -> fetchReport(stockCode, section, properties.getMaxFinancialPeriods(),
            refresh, background, marketDataService::getFinancialIndicators);
        case FUND_FLOW -> fetchFundFlow(stockCode);
        case OWNERSHIP -> fetchReport(stockCode, section, properties.getMaxOwnershipPeriods(),
            refresh, false, marketDataService::getShareholderConcentration);
        case EVENTS -> fetchEvents(stockCode);
      });
    }
    return futures;
  }

  private CompletableFuture<ResearchSection> fetchQuote(String stockCode) {
    CompletableFuture<ResearchSourceResult> quote = sourceCoordinator.fetch(
        new SourceRequestKey("quote", stockCode, null),
        properties.getQuoteTimeout(),
        () -> marketDataService.getQuoteResult(stockCode));
    return quote.thenApply(result -> sectionAssembler.assemble(List.of(result), result.data()));
  }

  private CompletableFuture<ProfilePart> fetchProfileBasic(
      String stockCode, boolean refresh, boolean background) {
    CompletableFuture<ResearchSourceResult> basic = sourceCoordinator.fetch(
        new SourceRequestKey("stock-basic", stockCode, null),
        properties.getEastmoneyTimeout(), refresh, background,
        () -> marketDataService.getPrimaryStockBasicInfo(stockCode));
    return basic.thenCompose(basicResult -> {
      CompletableFuture<ResearchSourceResult> enrichment = needsBasicEnrichment(basicResult)
          ? sourceCoordinator.fetch(
              new SourceRequestKey("stock-basic-eastmoney", stockCode, null),
              properties.getEastmoneyTimeout(), refresh, background,
              () -> marketDataService.getStockBasicInfoFromEastMoney(stockCode))
          : CompletableFuture.completedFuture(null);
      return enrichment.thenApply(enrichmentResult -> {
        ResearchSourceResult mergedBasic = mergeBasicResult(basicResult, enrichmentResult);
        List<ResearchSourceResult> sources = new ArrayList<>();
        sources.add(basicResult);
        if (enrichmentResult != null) {
          sources.add(enrichmentResult);
        }
        return new ProfilePart(sources, dataMap("basic", mergedBasic));
      });
    });
  }

  private CompletableFuture<ProfilePart> fetchProfileConcepts(
      String stockCode, boolean refresh, boolean background) {
    SourceRequestKey key = new SourceRequestKey("concepts", stockCode, null);
    return sourceCoordinator.fetch(key, properties.getEastmoneyTimeout(), refresh, background,
        () -> marketDataService.getConceptBlocks(stockCode))
        .thenApply(result -> {
          List<ResearchSourceResult> sources = new ArrayList<>();
          ResearchSourceResult available = withFallback(key, result, sources);
          return new ProfilePart(sources, dataMap("concepts", available));
        });
  }

  private record ProfilePart(List<ResearchSourceResult> sources, Map<String, Object> data) {}

  private ResearchSection assembleProfile(ProfilePart... parts) {
    List<ResearchSourceResult> sources = new ArrayList<>();
    Map<String, Object> data = new LinkedHashMap<>();
    for (ProfilePart part : parts) {
      sources.addAll(part.sources());
      data.putAll(part.data());
    }
    return sectionAssembler.assemble(sources, data);
  }

  private CompletableFuture<ResearchSection> fetchReport(
      String stockCode, ResearchSectionType section, int limit, boolean refresh, boolean background,
      BiFunction<String, Integer, DataResult<?>> fetcher) {
    SourceRequestKey key = new SourceRequestKey(section.apiValue(), stockCode, limit);
    return sourceCoordinator.fetch(key, properties.getEastmoneyTimeout(), refresh, background,
        () -> fetcher.apply(stockCode, limit))
        .thenApply(result -> {
          List<ResearchSourceResult> sources = new ArrayList<>();
          ResearchSourceResult available = withFallback(key, result, sources);
          return sectionAssembler.assemble(sources, available.data());
        });
  }

  private ResearchSourceResult withFallback(
      SourceRequestKey key, ResearchSourceResult result, List<ResearchSourceResult> sources) {
    sources.add(result);
    if (result.status() == ResearchSourceStatus.FAILED) {
      ResearchSourceResult cached = sourceCoordinator.fallback(key);
      if (cached != null) {
        sources.add(cached);
        return cached;
      }
    }
    return result;
  }

  private CompletableFuture<ResearchSection> fetchFundFlow(String stockCode) {
    CompletableFuture<ResearchSourceResult> daily = sourceCoordinator.fetch(
        new SourceRequestKey("fund-flow-daily", stockCode, 30),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getFundFlowDaily(stockCode, 30));
    return daily.thenApply(result -> sectionAssembler.assemble(
        List.of(result), dataMap("daily", result)));
  }

  private CompletableFuture<ResearchSection> fetchEvents(String stockCode) {
    int limit = properties.getMaxEventItemsPerType();
    CompletableFuture<ResearchSourceResult> announcements = sourceCoordinator.fetch(
        new SourceRequestKey("announcements", stockCode, limit),
        properties.getCninfoTimeout(),
        () -> marketDataService.getAnnouncements(stockCode, limit));
    CompletableFuture<ResearchSourceResult> reports = sourceCoordinator.fetch(
        new SourceRequestKey("research-reports", stockCode, limit),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getResearchReports(stockCode, limit));
    CompletableFuture<ResearchSourceResult> news = sourceCoordinator.fetch(
        new SourceRequestKey("stock-news", stockCode, limit),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getStockNews(stockCode, limit));
    return CompletableFuture.allOf(announcements, reports, news).thenApply(_ -> {
      ResearchSourceResult announcementResult = announcements.join();
      ResearchSourceResult reportResult = reports.join();
      ResearchSourceResult newsResult = news.join();
      return sectionAssembler.assemble(
          List.of(announcementResult, reportResult, newsResult),
          eventMapper.toData(
              announcementResult.data(),
              reportResult.data(),
              newsResult.data()));
    });
  }

  private Map<String, Object> dataMap(Object... values) {
    Map<String, Object> data = new LinkedHashMap<>();
    for (int index = 0; index < values.length; index += 2) {
      String key = String.valueOf(values[index]);
      ResearchSourceResult result = (ResearchSourceResult) values[index + 1];
      if (result.status() == ResearchSourceStatus.SUCCESS) {
        data.put(key, result.data());
      }
    }
    return data;
  }

  private boolean needsBasicEnrichment(ResearchSourceResult result) {
    // 爬虫在腾讯不可用或启用补全时已查询东财，字段仍缺失时不要再占一个限流时段。
    if (result.source() != null && result.source().contains("eastmoney")) {
      return false;
    }
    if (!(result.data() instanceof StockBasicInfo info)) {
      return true;
    }
    return !hasText(info.getIndustry())
        || !hasText(info.getListDate())
        || info.getTotalShares() == null
        || info.getFloatShares() == null
        || info.getFloatMarketCap() == null
        || info.getPrice() == null;
  }

  private ResearchSourceResult mergeBasicResult(
      ResearchSourceResult basicResult,
      ResearchSourceResult enrichmentResult) {
    if (enrichmentResult == null
        || enrichmentResult.status() == ResearchSourceStatus.FAILED
        || !(enrichmentResult.data() instanceof StockBasicInfo enriched)) {
      return basicResult;
    }
    if (!(basicResult.data() instanceof StockBasicInfo basic)) {
      return new ResearchSourceResult(
          basicResult.name(),
          enrichmentResult.status(),
          enrichmentResult.source(),
          enrichmentResult.fetchedAt(),
          enrichmentResult.elapsedMs(),
          enrichmentResult.stale(),
          enrichmentResult.failureType(),
          enrichmentResult.message(),
          enriched);
    }
    // 合并中的基础数据可能被多个请求共享。
    StockBasicInfo merged = new StockBasicInfo();
    mergeStockBasicInfo(merged, basic);
    mergeStockBasicInfo(merged, enriched);
    // 长期缓存的补充资料只有股本，用本次行情价格计算流通市值。
    if (merged.getFloatMarketCap() == null && basic.getPrice() != null && basic.getPrice().signum() > 0
        && merged.getFloatShares() != null && merged.getFloatShares().signum() > 0) {
      merged.setFloatMarketCap(basic.getPrice().multiply(merged.getFloatShares()));
    }
    return new ResearchSourceResult(
        basicResult.name(),
        basicResult.status(),
        mergeSource(basicResult.source(), enrichmentResult.source()),
        basicResult.fetchedAt(),
        sumElapsedMs(basicResult.elapsedMs(), enrichmentResult.elapsedMs()),
        basicResult.stale(),
        basicResult.failureType(),
        basicResult.message(),
        merged);
  }

  private void mergeStockBasicInfo(StockBasicInfo target, StockBasicInfo source) {
    if (target == null || source == null) {
      return;
    }
    if (!hasText(target.getCode())) {
      target.setCode(source.getCode());
    }
    if (!hasText(target.getName())) {
      target.setName(source.getName());
    }
    if (!hasText(target.getIndustry())) {
      target.setIndustry(source.getIndustry());
    }
    if (target.getTotalShares() == null) {
      target.setTotalShares(source.getTotalShares());
    }
    if (target.getFloatShares() == null) {
      target.setFloatShares(source.getFloatShares());
    }
    if (target.getMarketCap() == null) {
      target.setMarketCap(source.getMarketCap());
    }
    if (target.getFloatMarketCap() == null) {
      target.setFloatMarketCap(source.getFloatMarketCap());
    }
    if (!hasText(target.getListDate())) {
      target.setListDate(source.getListDate());
    }
    if (target.getPrice() == null) {
      target.setPrice(source.getPrice());
    }
  }

  private String mergeSource(String primarySource, String enrichmentSource) {
    if (!hasText(primarySource)) {
      return enrichmentSource;
    }
    if (!hasText(enrichmentSource)) {
      return primarySource;
    }
    return primarySource + "+" + enrichmentSource;
  }

  private Long sumElapsedMs(Long first, Long second) {
    if (first == null) {
      return second;
    }
    if (second == null) {
      return first;
    }
    return first + second;
  }

  private boolean hasText(String value) {
    return value != null && !value.isBlank() && !"-".equals(value.trim());
  }

  private void awaitRequestDeadline(
      Map<ResearchSectionType, CompletableFuture<ResearchSection>> futures) {
    CompletableFuture<?>[] allFutures = futures.values().toArray(CompletableFuture[]::new);
    CompletableFuture.allOf(allFutures)
        .completeOnTimeout(null, properties.getRequestTimeout().toMillis(), TimeUnit.MILLISECONDS)
        .join();
  }

  private ResearchSection resolveFuture(
      ResearchSectionType sectionType,
      CompletableFuture<ResearchSection> future) {
    if (future.isDone() && !future.isCompletedExceptionally()) {
      return future.join();
    }
    ResearchSourceResult timeout = new ResearchSourceResult(
        sectionType.apiValue(),
        ResearchSourceStatus.FAILED,
        sectionType.apiValue(),
        null,
        null,
        false,
        ResearchFailureType.TIMEOUT,
        REQUEST_TIMEOUT_MESSAGE,
        null);
    return sectionAssembler.assemble(List.of(timeout), null);
  }

  private ResearchSnapshotStatus resolveSnapshotStatus(Collection<ResearchSection> sections) {
    boolean allFailed = sections.stream()
        .allMatch(section -> section.status() == ResearchSectionStatus.FAILED);
    if (allFailed) {
      return ResearchSnapshotStatus.FAILED;
    }
    boolean partial = sections.stream().anyMatch(section ->
        section.status() == ResearchSectionStatus.DEGRADED
            || section.status() == ResearchSectionStatus.FAILED);
    return partial ? ResearchSnapshotStatus.PARTIAL : ResearchSnapshotStatus.FULL;
  }
}
