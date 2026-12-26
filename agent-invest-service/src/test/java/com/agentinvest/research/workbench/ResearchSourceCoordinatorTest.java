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

  private static void await(CountDownLatch latch) {
    try {
      latch.await(2, TimeUnit.SECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
