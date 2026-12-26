package com.agentinvest.research.workbench;

import com.agentinvest.research.workbench.model.ResearchFailureType;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;
import com.stock.crawler.model.ConceptBlockResult;
import com.stock.crawler.model.DataResult;
import com.stock.crawler.util.CrawlerRequestPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** 并行执行、合并并限时等待工作台数据源请求。 */
@Component
@Slf4j
public class ResearchSourceCoordinator {

  private static final String TIMEOUT_MESSAGE = "数据源响应超过工作台等待时间";
  private static final String UPSTREAM_MESSAGE = "上游数据源暂时不可用";
  private static final long ATTEMPT_MS = CrawlerRequestPolicy.interactive().callDeadline().toMillis();
  // 按上游主机分别排队，互不占位：画像走 push2，财务与股东走 datacenter，日资金流走 push2his；
  // 名单以外的来源不入队。
  private static final Set<String> PROFILE_QUEUE_SOURCES =
      Set.of("stock-basic-eastmoney", "concepts");
  private static final Set<String> REPORT_QUEUE_SOURCES =
      Set.of("financials", "ownership");
  private static final Set<String> FUND_FLOW_QUEUE_SOURCES =
      Set.of("fund-flow-daily");
  private static final Set<String> RETRYABLE_PROFILE_SOURCES =
      Set.of("stock-basic-eastmoney", "concepts");

  private final ExecutorService executorService;
  private final MeterRegistry meterRegistry;
  private final ResearchWorkbenchProperties properties;
  private final ConcurrentHashMap<SourceRequestKey, InflightRequest> inflight =
      new ConcurrentHashMap<>();
  private final ResearchSourceQueue profileQueue = new ResearchSourceQueue();
  private final ResearchSourceQueue reportQueue = new ResearchSourceQueue();
  private final ResearchSourceQueue fundFlowQueue = new ResearchSourceQueue();
  private final ResearchSourceCache cache;

  public ResearchSourceCoordinator(
      @Qualifier("virtualThreadExecutor") ExecutorService executorService,
      MeterRegistry meterRegistry,
      ResearchWorkbenchProperties properties) {
    this.executorService = executorService;
    this.meterRegistry = meterRegistry;
    this.properties = properties;
    this.cache = new ResearchSourceCache(meterRegistry);
  }

  public CompletableFuture<ResearchSourceResult> fetch(
      SourceRequestKey key,
      Duration timeout,
      Supplier<? extends DataResult<?>> supplier) {
    return fetch(key, timeout, false, false, supplier);
  }

  ResearchSourceResult fallback(SourceRequestKey key) {
    return cache.get(key, true);
  }

  CompletableFuture<ResearchSourceResult> fetch(
      SourceRequestKey key, Duration timeout, boolean refresh, boolean background,
      Supplier<? extends DataResult<?>> supplier) {
    if (!refresh) {
      ResearchSourceResult cached = cache.get(key, false);
      if (cached != null) return CompletableFuture.completedFuture(cached);
    }
    long now = System.nanoTime();
    InflightRequest candidate = new InflightRequest(now, background && !refresh);
    InflightRequest request = inflight.compute(key, (_, existing) ->
        existing != null && !isExpired(existing, now) ? existing : candidate);
    if (request == candidate) {
      try {
        request.future.completeAsync(() -> {
          try {
            SourceOutcome outcome = invoke(key, request, timeout, supplier);
            if (cache.supports(key)) {
              // 已被替换的请求不能回写缓存，调用方拿到结果后立即刷新时缓存必须已就绪。
              inflight.computeIfPresent(key, (_, current) -> {
                if (current == request) cache.store(key, mapResult(key.sourceName(), outcome));
                return current;
              });
            }
            return outcome;
          } finally {
            inflight.remove(key, request);
          }
        }, executorService);
      } catch (RejectedExecutionException ex) {
        inflight.remove(key, request);
        request.future.complete(SourceOutcome.upstream(null));
      }
    } else {
      if (!background || refresh) {
        ResearchSourceQueue queue = queueFor(key.sourceName());
        if (queue != null) {
          // 与入队用同一条队列的锁，避免合并前台请求时错过提升。
          synchronized (queue) {
            request.background = false;
            queue.promote(request);
          }
        }
      }
      meterRegistry.counter(
          "agentinvest.stock.research.inflight.coalesced",
          "source", key.sourceName()).increment();
    }

    CompletableFuture<SourceOutcome> shared = request.future;
    long startedAt = System.nanoTime();
    CompletableFuture<SourceOutcome> callerView = shared.copy()
        .completeOnTimeout(SourceOutcome.timeout(key.sourceName()), timeout.toMillis(),
            TimeUnit.MILLISECONDS);
    return callerView.thenApply(outcome -> {
      ResearchSourceResult result = mapResult(key.sourceName(), outcome);
      recordMetrics(key.sourceName(), result, startedAt);
      return result;
    });
  }

  int inflightRequestCount() {
    return inflight.size();
  }

  // 入队、提升和释放都按来源名解析队列，同一次请求及其重试始终落在同一条队列。
  private ResearchSourceQueue queueFor(String sourceName) {
    if (PROFILE_QUEUE_SOURCES.contains(sourceName)) return profileQueue;
    if (REPORT_QUEUE_SOURCES.contains(sourceName)) return reportQueue;
    if (FUND_FLOW_QUEUE_SOURCES.contains(sourceName)) return fundFlowQueue;
    return null;
  }

  private SourceOutcome invoke(
      SourceRequestKey key, InflightRequest request, Duration timeout,
      Supplier<? extends DataResult<?>> supplier) {
    long budgetMs = Math.min(timeout.toMillis(), properties.getRequestTimeout().toMillis());
    SourceOutcome first = attempt(key, request, budgetMs, supplier);
    // 全部调用方共享一次重试。重新入队，其他分区可先使用限流时段。
    if (RETRYABLE_PROFILE_SOURCES.contains(key.sourceName()) && retryable(first)
        && !Thread.currentThread().isInterrupted()
        && budgetMs - elapsedMs(request.startedAtNanos) >= ATTEMPT_MS) {
      meterRegistry.counter("agentinvest.stock.research.retries", "source", key.sourceName()).increment();
      return attempt(key, request, budgetMs, supplier);
    }
    return first;
  }

  private boolean retryable(SourceOutcome outcome) {
    DataResult<?> result = outcome.result();
    if (outcome.failureType() != null || result == null || result.isSuccess()) return false;
    // 爬虫 DataResult 只保留错误消息，明确排除风控、429、熔断、解析失败等。
    String message = result.getMessage();
    return message != null && (message.startsWith("Network error [attempt ")
        || message.startsWith("HTTP 5") || message.startsWith("HTTP attempt deadline exceeded")
        || message.startsWith("Crawler HTTP call deadline exceeded")
        || message.startsWith("Deadline exhausted before provider throttle slot")
        || message.startsWith("Deadline exhausted waiting for provider throttle"));
  }

  private SourceOutcome attempt(
      SourceRequestKey key, InflightRequest request, long budgetMs,
      Supplier<? extends DataResult<?>> supplier) {
    long startedAt = System.nanoTime();
    boolean acquired = false;
    ResearchSourceQueue queue = queueFor(key.sourceName());
    try {
      if (queue != null) {
        // 日资金流可能再走一次新浪回退，其余交互请求给爬虫预留一次调用预算。
        long reserveMs = "fund-flow-daily".equals(key.sourceName()) ? 2 * ATTEMPT_MS : ATTEMPT_MS;
        long waitMs = budgetMs - Math.min(budgetMs / 2, reserveMs) - elapsedMs(request.startedAtNanos);
        if (waitMs < 0) return SourceOutcome.timeout(key.sourceName());
        // 读取优先级和入队原子化，避免合并前台请求时错过提升。
        synchronized (queue) {
          acquired = queue.acquire(request, request.background, waitMs);
        }
        meterRegistry.timer("agentinvest.stock.research.queue.duration", "source", key.sourceName())
            .record(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
        if (!acquired) return SourceOutcome.timeout(key.sourceName());
      }
      DataResult<?> result = supplier.get();
      if (result == null) {
        return SourceOutcome.upstream(DataResult.failure(
            key.sourceName(), UPSTREAM_MESSAGE, elapsedMs(startedAt)));
      }
      return new SourceOutcome(result, null);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      return SourceOutcome.timeout(key.sourceName());
    } catch (RuntimeException exception) {
      log.warn("research_source_failed source={}", key.sourceName(), exception);
      return SourceOutcome.upstream(DataResult.failure(
          key.sourceName(), UPSTREAM_MESSAGE, elapsedMs(startedAt)));
    } finally {
      if (queue != null && acquired) queue.release();
    }
  }

  private ResearchSourceResult mapResult(String name, SourceOutcome outcome) {
    if (outcome.failureType() == ResearchFailureType.TIMEOUT) {
      return new ResearchSourceResult(
          name,
          ResearchSourceStatus.FAILED,
          name,
          null,
          null,
          false,
          ResearchFailureType.TIMEOUT,
          TIMEOUT_MESSAGE,
          null);
    }
    DataResult<?> result = outcome.result();
    if (result == null || !result.isSuccess() || result.getData() == null) {
      return new ResearchSourceResult(
          name,
          ResearchSourceStatus.FAILED,
          result == null ? name : result.getSource(),
          result == null ? null : result.getFetchedAt(),
          result == null ? null : result.getElapsedMs(),
          result != null && result.isStale(),
          outcome.failureType() == null ? ResearchFailureType.UPSTREAM : outcome.failureType(),
          safeFailureMessage(),
          null);
    }
    boolean empty = result.getData() instanceof Collection<?> collection && collection.isEmpty()
        || result.getData() instanceof ConceptBlockResult concepts
            && (concepts.getBoards() == null || concepts.getBoards().isEmpty())
            && (concepts.getConceptTags() == null || concepts.getConceptTags().isEmpty());
    ResearchSourceStatus status = empty ? ResearchSourceStatus.EMPTY : ResearchSourceStatus.SUCCESS;
    return new ResearchSourceResult(
        name,
        status,
        result.getSource(),
        result.getFetchedAt(),
        result.getElapsedMs(),
        result.isStale(),
        null,
        result.getMessage(),
        result.getData());
  }

  private String safeFailureMessage() {
    return UPSTREAM_MESSAGE;
  }

  private void recordMetrics(String source, ResearchSourceResult result, long startedAt) {
    // 该指标描述调用方实际观察到的等待时间；合并请求的每个调用方各记录一次。
    Timer.builder("agentinvest.stock.research.source.duration")
        .tag("source", source)
        .tag("result", result.status().name())
        .register(meterRegistry)
        .record(Duration.ofNanos(System.nanoTime() - startedAt));
    if (result.status() == ResearchSourceStatus.FAILED) {
      String failureType = result.failureType() == null ? "UNKNOWN" : result.failureType().name();
      meterRegistry.counter(
          "agentinvest.stock.research.source.failures",
          "source", source,
          "failureType", failureType).increment();
      if (result.failureType() == ResearchFailureType.TIMEOUT) {
        meterRegistry.counter(
            "agentinvest.stock.research.source.timeouts",
            "source", source).increment();
      }
    }
  }

  private long elapsedMs(long startedAt) {
    return (System.nanoTime() - startedAt) / 1_000_000L;
  }

  private boolean isExpired(InflightRequest request, long now) {
    return now - request.startedAtNanos >= properties.getMaxInflightDuration().toNanos();
  }

  private static final class InflightRequest {
    private final CompletableFuture<SourceOutcome> future = new CompletableFuture<>();
    private final long startedAtNanos;
    private boolean background;

    private InflightRequest(long startedAtNanos, boolean background) {
      this.startedAtNanos = startedAtNanos;
      this.background = background;
    }
  }

  private record SourceOutcome(DataResult<?> result, ResearchFailureType failureType) {

    private static SourceOutcome timeout(String source) {
      return new SourceOutcome(DataResult.failure(source, TIMEOUT_MESSAGE, 0L),
          ResearchFailureType.TIMEOUT);
    }

    private static SourceOutcome upstream(DataResult<?> result) {
      return new SourceOutcome(result, ResearchFailureType.UPSTREAM);
    }
  }
}
