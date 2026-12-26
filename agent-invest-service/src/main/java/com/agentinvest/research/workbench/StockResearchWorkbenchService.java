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
import com.stock.crawler.model.StockBasicInfo;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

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
    String normalizedCode = StockCodeValidator.validate(stockCode);
    Set<ResearchSectionType> sections = requestedSections == null || requestedSections.isEmpty()
        ? Set.of(ResearchSectionType.QUOTE)
        : requestedSections;
    Map<ResearchSectionType, CompletableFuture<ResearchSection>> futures = new LinkedHashMap<>();
    sections.forEach(section -> futures.put(section, fetchSection(normalizedCode, section)));
    awaitRequestDeadline(futures);

    Map<String, ResearchSection> results = new LinkedHashMap<>();
    futures.forEach((type, future) -> results.put(type.apiValue(), resolveFuture(type, future)));
    ResearchSnapshotStatus status = resolveSnapshotStatus(results.values());
    meterRegistry.counter(
        "agentinvest.stock.research.requests",
        "result", status.name()).increment();
    return new ResearchSnapshot(normalizedCode, status, OffsetDateTime.now(), Map.copyOf(results));
  }

  private CompletableFuture<ResearchSection> fetchSection(
      String stockCode,
      ResearchSectionType section) {
    return switch (section) {
      case QUOTE -> fetchQuote(stockCode);
      case PROFILE -> fetchProfile(stockCode);
      case FINANCIALS -> fetchFinancials(stockCode);
      case FUND_FLOW -> fetchFundFlow(stockCode);
      case OWNERSHIP -> fetchOwnership(stockCode);
      case EVENTS -> fetchEvents(stockCode);
    };
  }

  private CompletableFuture<ResearchSection> fetchQuote(String stockCode) {
    CompletableFuture<ResearchSourceResult> quote = sourceCoordinator.fetch(
        new SourceRequestKey("quote", stockCode, null),
        properties.getQuoteTimeout(),
        () -> marketDataService.getQuoteResult(stockCode));
    return quote.thenApply(result -> sectionAssembler.assemble(List.of(result), result.data()));
  }

  private CompletableFuture<ResearchSection> fetchProfile(String stockCode) {
    CompletableFuture<ResearchSourceResult> basic = sourceCoordinator.fetch(
        new SourceRequestKey("stock-basic", stockCode, null),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getStockBasicInfo(stockCode));
    CompletableFuture<ResearchSourceResult> concepts = sourceCoordinator.fetch(
        new SourceRequestKey("concepts", stockCode, null),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getConceptBlocks(stockCode));
    return basic.thenCompose(basicResult -> {
      CompletableFuture<ResearchSourceResult> enrichment = needsBasicEnrichment(basicResult.data())
          ? sourceCoordinator.fetch(
              new SourceRequestKey("stock-basic-eastmoney", stockCode, null),
              properties.getEastmoneyTimeout(),
              () -> marketDataService.getStockBasicInfoFromEastMoney(stockCode))
          : CompletableFuture.completedFuture(null);
      return enrichment.thenCombine(concepts, (enrichmentResult, conceptsResult) -> {
        ResearchSourceResult mergedBasic = mergeBasicResult(basicResult, enrichmentResult);
        List<ResearchSourceResult> sources = new ArrayList<>();
        sources.add(basicResult);
        if (enrichmentResult != null) {
          sources.add(enrichmentResult);
        }
        sources.add(conceptsResult);
        return sectionAssembler.assemble(
            sources,
            dataMap("basic", mergedBasic, "concepts", conceptsResult));
      });
    });
  }

  private CompletableFuture<ResearchSection> fetchFinancials(String stockCode) {
    int limit = properties.getMaxFinancialPeriods();
    CompletableFuture<ResearchSourceResult> financials = sourceCoordinator.fetch(
        new SourceRequestKey("financials", stockCode, limit),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getFinancialIndicators(stockCode, limit));
    return financials.thenApply(result -> sectionAssembler.assemble(List.of(result), result.data()));
  }

  private CompletableFuture<ResearchSection> fetchFundFlow(String stockCode) {
    CompletableFuture<ResearchSourceResult> daily = sourceCoordinator.fetch(
        new SourceRequestKey("fund-flow-daily", stockCode, 30),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getFundFlowDaily(stockCode, 30));
    return daily.thenApply(result -> sectionAssembler.assemble(
        List.of(result), dataMap("daily", result)));
  }

  private CompletableFuture<ResearchSection> fetchOwnership(String stockCode) {
    int limit = properties.getMaxOwnershipPeriods();
    CompletableFuture<ResearchSourceResult> ownership = sourceCoordinator.fetch(
        new SourceRequestKey("ownership", stockCode, limit),
        properties.getEastmoneyTimeout(),
        () -> marketDataService.getShareholderConcentration(stockCode, limit));
    return ownership.thenApply(result -> sectionAssembler.assemble(List.of(result), result.data()));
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
      if (result.status() != ResearchSourceStatus.FAILED) {
        data.put(key, result.data());
      }
    }
    return data;
  }

  private boolean needsBasicEnrichment(Object data) {
    if (!(data instanceof StockBasicInfo info)) {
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
    mergeStockBasicInfo(basic, enriched);
    return new ResearchSourceResult(
        basicResult.name(),
        basicResult.status(),
        mergeSource(basicResult.source(), enrichmentResult.source()),
        basicResult.fetchedAt(),
        sumElapsedMs(basicResult.elapsedMs(), enrichmentResult.elapsedMs()),
        basicResult.stale(),
        basicResult.failureType(),
        basicResult.message(),
        basic);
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
