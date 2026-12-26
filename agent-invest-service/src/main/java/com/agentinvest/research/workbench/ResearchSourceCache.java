package com.agentinvest.research.workbench;

import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.stock.crawler.model.ConceptBlock;
import com.stock.crawler.model.ConceptBlockResult;
import com.stock.crawler.model.StockBasicInfo;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.BeanUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 以数据源的原始采集时间为准，行情字段、画像和报表分别过期。 */
final class ResearchSourceCache {

  private static final Duration QUOTE_AGE = Duration.ofSeconds(10);
  private static final Duration CONCEPT_RETENTION = Duration.ofDays(1);
  private static final Policy REPORT = new Policy(Duration.ofMinutes(15), Duration.ofHours(4));
  private static final Map<String, Policy> POLICIES = Map.of(
      "financials", REPORT, "ownership", REPORT,
      "stock-basic", new Policy(QUOTE_AGE, Duration.ZERO),
      "stock-basic-eastmoney", new Policy(Duration.ofHours(6), Duration.ZERO),
      "concepts", new Policy(Duration.ofHours(1), CONCEPT_RETENTION));

  private final Cache<SourceRequestKey, ResearchSourceResult> entries = Caffeine.newBuilder()
      .maximumSize(1536)
      .expireAfterWrite(CONCEPT_RETENTION)
      .build();
  private final MeterRegistry registry;

  ResearchSourceCache(MeterRegistry registry) {
    this.registry = registry;
  }

  boolean supports(SourceRequestKey key) {
    return POLICIES.containsKey(key.sourceName());
  }

  ResearchSourceResult get(SourceRequestKey key, boolean fallback) {
    var cached = entries.getIfPresent(key);
    if (cached == null) return null;
    var policy = POLICIES.get(key.sourceName());
    Duration age = Duration.between(cached.fetchedAt(), Instant.now());
    if (age.isNegative() || age.compareTo(fallback ? policy.retention() : policy.freshness()) >= 0) {
      return null;
    }
    registry.counter("agentinvest.stock.research.cache.hits", "source", key.sourceName(),
        "kind", fallback ? "fallback" : "fresh").increment();
    return new ResearchSourceResult(
        fallback ? key.sourceName() + "-cache" : key.sourceName(), ResearchSourceStatus.SUCCESS,
        cached.source(), cached.fetchedAt(), 0L, fallback, null,
        fallback ? "上游查询失败，使用最近成功数据" : "缓存命中",
        copy(cached.data(), age.compareTo(QUOTE_AGE) >= 0));
  }

  void store(SourceRequestKey key, ResearchSourceResult result) {
    if (Boolean.TRUE.equals(result.stale()) || result.fetchedAt() == null) return;
    if (result.status() == ResearchSourceStatus.EMPTY) {
      entries.invalidate(key);
      return;
    }
    if (result.status() != ResearchSourceStatus.SUCCESS) return;
    if (result.data() instanceof StockBasicInfo info) {
      if ("stock-basic-eastmoney".equals(key.sourceName())) {
        if (!hasText(info.getIndustry()) && !hasText(info.getListDate())) return;
      } else if (info.getPrice() == null && !hasText(info.getName())) {
        return;
      }
    }
    Object data = copy(result.data(), false);
    if (data != null) {
      entries.put(key, new ResearchSourceResult(result.name(), result.status(), result.source(),
          result.fetchedAt(), 0L, false, null, "缓存命中", data));
    }
  }

  private boolean hasText(String text) {
    return text != null && !text.isBlank() && !"-".equals(text.trim());
  }

  // 爬虫返回可变对象，缓存和调用方不能共享可修改的画像字段。
  private Object copy(Object data, boolean omitQuotes) {
    if (data instanceof StockBasicInfo basic) {
      var copy = new StockBasicInfo();
      BeanUtils.copyProperties(basic, copy);
      if (omitQuotes) {
        copy.setPrice(null);
        copy.setMarketCap(null);
        copy.setFloatMarketCap(null);
      }
      return copy;
    }
    if (data instanceof ConceptBlockResult concepts) {
      var copy = new ConceptBlockResult();
      copy.setTotal(concepts.getTotal());
      if (concepts.getConceptTags() != null) {
        copy.setConceptTags(concepts.getConceptTags().stream().filter(Objects::nonNull).toList());
      }
      if (concepts.getBoards() != null) {
        copy.setBoards(concepts.getBoards().stream().filter(Objects::nonNull)
            .map(board -> ConceptBlock.builder().name(board.getName()).code(board.getCode())
                .changePercent(omitQuotes ? null : board.getChangePercent())
                .leadStock(omitQuotes ? null : board.getLeadStock()).build())
            .toList());
      }
      return copy;
    }
    if (data instanceof List<?> rows && rows.stream().noneMatch(Objects::isNull)) {
      return List.copyOf(rows);
    }
    return null;
  }

  private record Policy(Duration freshness, Duration retention) {}
}
