package com.agentinvest.research.workbench;

import com.agentinvest.research.workbench.model.ResearchFailureType;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;
import com.stock.crawler.model.DataResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** 并行执行、合并并限时等待工作台数据源请求。 */
@Component
@Slf4j
public class ResearchSourceCoordinator {

  private static final String TIMEOUT_MESSAGE = "数据源响应超过工作台等待时间";
  private static final String UPSTREAM_MESSAGE = "上游数据源暂时不可用";

  private final ExecutorService executorService;
  private final MeterRegistry meterRegistry;
  private final ResearchWorkbenchProperties properties;
  private final ConcurrentHashMap<SourceRequestKey, InflightRequest> inflight =
      new ConcurrentHashMap<>();

  public ResearchSourceCoordinator(
      @Qualifier("virtualThreadExecutor") ExecutorService executorService,
      MeterRegistry meterRegistry,
      ResearchWorkbenchProperties properties) {
    this.executorService = executorService;
    this.meterRegistry = meterRegistry;
    this.properties = properties;
  }

  public CompletableFuture<ResearchSourceResult> fetch(
      SourceRequestKey key,
      Duration timeout,
      Supplier<? extends DataResult<?>> supplier) {
    AtomicBoolean createdFlag = new AtomicBoolean(false);
    long now = System.nanoTime();
    InflightRequest request = inflight.compute(key, (_, existing) -> {
      if (existing != null && !isExpired(existing, now)) {
        return existing;
      }
      createdFlag.set(true);
      return new InflightRequest(
          CompletableFuture.supplyAsync(() -> invoke(key, supplier), executorService),
          now);
    });
    if (createdFlag.get()) {
      request.future().whenComplete((_, _) -> inflight.remove(key, request));
    } else {
      meterRegistry.counter(
          "agentinvest.stock.research.inflight.coalesced",
          "source", key.sourceName()).increment();
    }

    CompletableFuture<SourceOutcome> shared = request.future();
    long startedAt = System.nanoTime();
    CompletableFuture<SourceOutcome> callerView = shared.copy()
        .completeOnTimeout(SourceOutcome.timeout(key.sourceName()), timeout.toMillis(),
            java.util.concurrent.TimeUnit.MILLISECONDS);
    return callerView.thenApply(outcome -> {
      ResearchSourceResult result = mapResult(key.sourceName(), outcome);
      recordMetrics(key.sourceName(), result, startedAt);
      return result;
    });
  }

  int inflightRequestCount() {
    return inflight.size();
  }

  private SourceOutcome invoke(
      SourceRequestKey key,
      Supplier<? extends DataResult<?>> supplier) {
    long startedAt = System.nanoTime();
    try {
      DataResult<?> result = supplier.get();
      if (result == null) {
        return SourceOutcome.upstream(DataResult.failure(
            key.sourceName(), UPSTREAM_MESSAGE, elapsedMs(startedAt)));
      }
      return new SourceOutcome(result, null);
    } catch (RuntimeException exception) {
      log.warn("research_source_failed source={}", key.sourceName(), exception);
      return SourceOutcome.upstream(DataResult.failure(
          key.sourceName(), UPSTREAM_MESSAGE, elapsedMs(startedAt)));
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
    ResearchSourceStatus status = result.getData() instanceof Collection<?> collection
        && collection.isEmpty()
        ? ResearchSourceStatus.EMPTY
        : ResearchSourceStatus.SUCCESS;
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
    return now - request.startedAtNanos() >= properties.getMaxInflightDuration().toNanos();
  }

  private record InflightRequest(
      CompletableFuture<SourceOutcome> future,
      long startedAtNanos) {}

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
