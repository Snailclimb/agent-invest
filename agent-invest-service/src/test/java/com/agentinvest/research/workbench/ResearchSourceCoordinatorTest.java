package com.agentinvest.research.workbench;

import com.agentinvest.research.workbench.model.ResearchFailureType;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;
import com.stock.crawler.model.DataResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class ResearchSourceCoordinatorTest {

  @Test
  void fetch_coalescesIdenticalInflightRequests() throws Exception {
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      ResearchSourceCoordinator coordinator = coordinator(executor);
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger calls = new AtomicInteger();
      Supplier<DataResult<?>> supplier = () -> {
        calls.incrementAndGet();
        entered.countDown();
        await(release);
        return DataResult.success(List.of("item"), "events:test", 12L);
      };
      SourceRequestKey key = new SourceRequestKey("events", "600519", 20);

      var first = coordinator.fetch(key, Duration.ofSeconds(2), supplier);
      assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
      var second = coordinator.fetch(key, Duration.ofSeconds(2), supplier);
      release.countDown();

      assertThat(first.join().status()).isEqualTo(ResearchSourceStatus.SUCCESS);
      assertThat(second.join().status()).isEqualTo(ResearchSourceStatus.SUCCESS);
      assertThat(calls).hasValue(1);
      assertThat(coordinator.inflightRequestCount()).isZero();
    }
  }

  @Test
  void fetch_timeoutDoesNotCompleteOrRemoveSharedFuture() throws Exception {
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      ResearchSourceCoordinator coordinator = coordinator(executor);
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger calls = new AtomicInteger();
      Supplier<DataResult<?>> supplier = () -> {
        calls.incrementAndGet();
        entered.countDown();
        await(release);
        return DataResult.success(List.of("late"), "events:test", 50L);
      };
      SourceRequestKey key = new SourceRequestKey("events", "600519", 20);

      ResearchSourceResult timedOut = coordinator
          .fetch(key, Duration.ofMillis(50), supplier)
          .join();
      assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
      assertThat(timedOut.status()).isEqualTo(ResearchSourceStatus.FAILED);
      assertThat(timedOut.failureType()).isEqualTo(ResearchFailureType.TIMEOUT);
      assertThat(coordinator.inflightRequestCount()).isEqualTo(1);

      var second = coordinator.fetch(key, Duration.ofSeconds(2), supplier);
      release.countDown();

      assertThat(second.join().data()).isEqualTo(List.of("late"));
      assertThat(calls).hasValue(1);
      assertThat(coordinator.inflightRequestCount()).isZero();
    }
  }

  @Test
  void blockedConceptsDoNotHoldUpFinancialsOrQuotes() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      var entered = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var calls = new AtomicInteger();
      var first = coordinator.fetch(new SourceRequestKey("concepts", "600519", null),
          Duration.ofSeconds(3), () -> {
            entered.countDown();
            await(release);
            return DataResult.success("concept", "test", 1);
          });
      assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
      Supplier<DataResult<?>> financials = () -> {
        calls.incrementAndGet();
        return DataResult.success(List.of("row"), "financials:test", 2);
      };
      try {
        // 画像队列被占用期间，财报队列和未入队的行情照常返回。
        var report = coordinator.fetch(new SourceRequestKey("financials", "600519", 12),
            Duration.ofSeconds(3), financials).join();
        assertThat(report.status()).isEqualTo(ResearchSourceStatus.SUCCESS);
        assertThat(calls).hasValue(1);
        assertThat(coordinator.fetch(new SourceRequestKey("quote", "600519", null),
            Duration.ofSeconds(3), () -> DataResult.success("quote", "test", 1)).join().data())
            .isEqualTo("quote");
      } finally {
        release.countDown();
      }
      assertThat(first.join().status()).isEqualTo(ResearchSourceStatus.SUCCESS);
    }
  }

  @Test
  void blockedFinancialsDoNotHoldUpBasicEnrichment() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      var entered = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var financials = coordinator.fetch(new SourceRequestKey("financials", "600519", 12),
          Duration.ofSeconds(3), () -> {
            entered.countDown();
            await(release);
            return DataResult.success(List.of("row"), "financials:test", 2);
          });
      assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
      try {
        var basic = coordinator.fetch(new SourceRequestKey("stock-basic-eastmoney", "600519", null),
            Duration.ofSeconds(3), () -> DataResult.success("basic", "test", 1)).join();
        assertThat(basic.status()).isEqualTo(ResearchSourceStatus.SUCCESS);
        assertThat(basic.data()).isEqualTo("basic");
      } finally {
        release.countDown();
      }
      assertThat(financials.join().status()).isEqualTo(ResearchSourceStatus.SUCCESS);
    }
  }

  @Test
  void blockedFundFlowDoesNotHoldUpFinancials() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      var entered = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var fundFlow = coordinator.fetch(new SourceRequestKey("fund-flow-daily", "600519", 30),
          Duration.ofSeconds(3), () -> {
            entered.countDown();
            await(release);
            return DataResult.success(List.of("row"), "fund-flow-daily:test", 2);
          });
      assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
      try {
        // 日资金流队列被占用期间，财报队列照常返回。
        var financials = coordinator.fetch(new SourceRequestKey("financials", "600519", 12),
            Duration.ofSeconds(3), () -> DataResult.success(List.of("row"), "financials:test", 2)).join();
        assertThat(financials.status()).isEqualTo(ResearchSourceStatus.SUCCESS);
        assertThat(fundFlow.isDone()).isFalse();
      } finally {
        release.countDown();
      }
      assertThat(fundFlow.join().status()).isEqualTo(ResearchSourceStatus.SUCCESS);
    }
  }

  @Test
  void reportSourcesStaySerializedInOneQueue() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      assertQueuedBehind(coordinator,
          new SourceRequestKey("financials", "600519", 12),
          new SourceRequestKey("ownership", "600519", 12));
    }
  }

  @Test
  void fundFlowStaysSerializedInItsOwnQueue() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      assertQueuedBehind(coordinator,
          new SourceRequestKey("fund-flow-daily", "600519", 30),
          new SourceRequestKey("fund-flow-daily", "000858", 30));
    }
  }

  @Test
  void profileSourcesStaySerializedInOneQueue() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      assertQueuedBehind(coordinator,
          new SourceRequestKey("stock-basic-eastmoney", "600519", null),
          new SourceRequestKey("concepts", "600519", null));
    }
  }

  @Test
  void reportCacheSeparatesPeriodsAndCoalescesConcurrentRefreshes() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      var entered = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var calls = new AtomicInteger();
      var key = new SourceRequestKey("ownership", "600519", 12);
      var timeout = Duration.ofSeconds(2);
      Supplier<DataResult<?>> supplier = () -> {
        calls.incrementAndGet();
        entered.countDown();
        await(release);
        return DataResult.success(List.of("data"), "source", 10);
      };
      var first = coordinator.fetch(key, timeout, true, false, supplier);
      assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
      var second = coordinator.fetch(key, timeout, true, false, supplier);
      release.countDown();
      assertThat(first.join().data()).isEqualTo(second.join().data());
      assertThat(coordinator.fetch(key, timeout, false, false, supplier).join().elapsedMs()).isZero();
      assertThat(calls).hasValue(1);
      coordinator.fetch(new SourceRequestKey("ownership", "600519", 4), timeout, false, false, supplier).join();
      assertThat(calls).hasValue(2);
    }
  }

  @Test
  void basicEnrichmentRetriesTransientErrorsOnceWithinBudgetAndHonorsRateLimits() {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var registry = new SimpleMeterRegistry();
      var coordinator = new ResearchSourceCoordinator(executor, registry, properties());
      var key = new SourceRequestKey("stock-basic-eastmoney", "sz000858", null);
      var timeout = Duration.ofSeconds(15);
      var calls = new AtomicInteger();
      var result = coordinator.fetch(key, timeout, () -> calls.incrementAndGet() == 1
          ? DataResult.failure("eastmoney", "Network error [attempt 1/1]: unexpected end of stream", 1)
          : DataResult.success("recovered", "eastmoney", 1)).join();
      assertThat(result.status()).isEqualTo(ResearchSourceStatus.SUCCESS);
      assertThat(calls).hasValue(2);
      assertThat(registry.get("agentinvest.stock.research.retries")
          .tag("source", key.sourceName()).counter().count()).isEqualTo(1);

      calls.set(0);
      for (String message : List.of("HTTP 503", "HTTP 429", "parse error")) {
        var failed = coordinator.fetch(key, timeout, true, false, () -> {
          calls.incrementAndGet();
          return DataResult.failure("eastmoney", message, 1);
        }).join();
        assertThat(failed.status()).isEqualTo(ResearchSourceStatus.FAILED);
        assertThat(calls.getAndSet(0)).isEqualTo(message.equals("HTTP 503") ? 2 : 1);
      }
      coordinator.fetch(key, Duration.ofSeconds(1), true, false, () -> {
        calls.incrementAndGet();
        return DataResult.failure("eastmoney", "Network error [attempt 1/1]", 1);
      }).join();
      assertThat(calls).hasValue(1);
    }
  }

  @Test
  void conceptRetryRespectsDeadlineAndTheFallbackHasAnExpiry() {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var coordinator = coordinator(executor);
      var key = new SourceRequestKey("concepts", "sh600519", null);
      var expired = DataResult.success(List.of("old"), "slist", 1);
      expired.setFetchedAt(java.time.Instant.now().minus(Duration.ofDays(2)));
      coordinator.fetch(key, Duration.ofSeconds(1), () -> expired).join();
      var calls = new AtomicInteger();
      var result = coordinator.fetch(key, Duration.ofSeconds(1), () -> {
        calls.incrementAndGet();
        return DataResult.failure("slist", "Network error [attempt 1/1]", 1);
      }).join();
      assertThat(result.status()).isEqualTo(ResearchSourceStatus.FAILED);
      assertThat(calls).hasValue(1);
      assertThat(coordinator.fallback(key)).isNull();
    }
  }

  @Test
  void fetch_mapsSuccessfulEmptyCollectionToEmpty() {
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      ResearchSourceCoordinator coordinator = coordinator(executor);

      ResearchSourceResult result = coordinator.fetch(
          new SourceRequestKey("financials", "600519", 12),
          Duration.ofSeconds(1),
          () -> DataResult.success(List.of(), "financial:test", 3L)).join();

      assertThat(result.status()).isEqualTo(ResearchSourceStatus.EMPTY);
      assertThat(result.failureType()).isNull();
    }
  }

  @Test
  void fetch_replacesExpiredInflightRequestWithoutLettingOldCompletionRemoveNewOne()
      throws Exception {
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      ResearchWorkbenchProperties properties = properties();
      properties.setMaxInflightDuration(Duration.ZERO);
      ResearchSourceCoordinator coordinator = coordinator(executor, properties);
      CountDownLatch releaseFirst = new CountDownLatch(1);
      CountDownLatch releaseSecond = new CountDownLatch(1);
      CountDownLatch secondEntered = new CountDownLatch(1);
      AtomicInteger calls = new AtomicInteger();
      SourceRequestKey key = new SourceRequestKey("events", "600519", 20);

      ResearchSourceResult first = coordinator.fetch(
          key,
          Duration.ofMillis(20),
          () -> {
            calls.incrementAndGet();
            await(releaseFirst);
            return DataResult.success(List.of("old"), "events:test", 50L);
          }).join();
      assertThat(first.failureType()).isEqualTo(ResearchFailureType.TIMEOUT);

      var second = coordinator.fetch(
          key,
          Duration.ofSeconds(1),
          () -> {
            calls.incrementAndGet();
            secondEntered.countDown();
            await(releaseSecond);
            return DataResult.success(List.of("new"), "events:test", 1L);
          });
      assertThat(secondEntered.await(1, TimeUnit.SECONDS)).isTrue();
      assertThat(calls).hasValue(2);

      releaseFirst.countDown();
      Thread.sleep(20);
      assertThat(coordinator.inflightRequestCount()).isEqualTo(1);
      releaseSecond.countDown();
      assertThat(second.join().data()).isEqualTo(List.of("new"));
      assertThat(waitUntilNoInflight(coordinator)).isTrue();
    }
  }

  private ResearchSourceCoordinator coordinator(ExecutorService executor) {
    return coordinator(executor, properties());
  }

  private ResearchSourceCoordinator coordinator(
      ExecutorService executor,
      ResearchWorkbenchProperties properties) {
    return new ResearchSourceCoordinator(executor, new SimpleMeterRegistry(), properties);
  }

  private ResearchWorkbenchProperties properties() {
    return new ResearchWorkbenchProperties();
  }

  private boolean waitUntilNoInflight(ResearchSourceCoordinator coordinator)
      throws InterruptedException {
    for (int attempt = 0; attempt < 20; attempt++) {
      if (coordinator.inflightRequestCount() == 0) {
        return true;
      }
      Thread.sleep(10);
    }
    return false;
  }

  /** 占住 first 所在队列期间，同队列的 rest 只会排队超时，释放后才真正执行。 */
  private void assertQueuedBehind(
      ResearchSourceCoordinator coordinator, SourceRequestKey first, SourceRequestKey... rest)
      throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var calls = new AtomicInteger();
    Supplier<DataResult<?>> queued = () -> {
      calls.incrementAndGet();
      return DataResult.success(List.of("row"), "test", 1);
    };
    var blocking = coordinator.fetch(first, Duration.ofSeconds(3), () -> {
      entered.countDown();
      await(release);
      return DataResult.success(List.of("first"), "test", 1);
    });
    assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
    try {
      for (var key : rest) {
        assertThat(coordinator.fetch(key, Duration.ofMillis(100), queued).join().failureType())
            .isEqualTo(ResearchFailureType.TIMEOUT);
      }
      assertThat(calls).hasValue(0);
    } finally {
      release.countDown();
    }
    assertThat(blocking.join().status()).isEqualTo(ResearchSourceStatus.SUCCESS);
    for (var key : rest) {
      assertThat(coordinator.fetch(key, Duration.ofSeconds(3), queued).join().status())
          .isEqualTo(ResearchSourceStatus.SUCCESS);
    }
    assertThat(calls).hasValue(rest.length);
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(2, TimeUnit.SECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
