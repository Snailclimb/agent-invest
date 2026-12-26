package com.agentinvest.research.workbench;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResearchSourceQueueTest {
  private final ResearchSourceQueue queue = new ResearchSourceQueue();
  private final List<String> order = new ArrayList<>();

  @Test
  void preservesFifoAndLetsBackgroundRunAfterThreeForegroundRequests() throws Exception {
    assertThat(queue.acquire(new Object(), false, 0)).isTrue();
    var requests = List.of(
        enqueue("b1", true, new Object()),
        enqueue("b2", true, new Object()),
        enqueue("f1", false, new Object()),
        enqueue("f2", false, new Object()),
        enqueue("f3", false, new Object()),
        enqueue("f4", false, new Object()));
    queue.release();

    for (var request : requests) assertThat(request.acquired()).isTrue();
    assertThat(order).containsExactly("f1", "f2", "f3", "b1", "f4", "b2");
  }

  @Test
  void promotesOnlyTheIdenticalTicketToTheTailOfTheForegroundQueue() throws Exception {
    Object running = new Object();
    assertThat(queue.acquire(running, true, 0)).isTrue();
    Object first = new String("same");
    Object second = new String("same");
    var b1 = enqueue("b1", true, first);
    var b2 = enqueue("b2", true, second);
    var f1 = enqueue("f1", false, new Object());
    queue.promote(second);
    var f2 = enqueue("f2", false, new Object());
    queue.promote(second);
    queue.promote(running);
    assertThat(queue.acquire(new Object(), false, 0)).isFalse();
    queue.release();

    for (var request : List.of(b1, b2, f1, f2)) assertThat(request.acquired()).isTrue();
    assertThat(order).containsExactly("f1", "b2", "f2", "b1");
  }

  @Test
  void removesTimedOutAndInterruptedTicketsEvenAfterPromotion() throws Exception {
    assertThat(queue.acquire(new Object(), true, 0)).isTrue();
    assertThat(queue.acquire(new Object(), false, 10)).isFalse();
    Object ticket = new Object();
    var waiting = enqueue("cancelled", true, ticket);
    queue.promote(ticket);
    waiting.thread().interrupt();
    assertThatThrownBy(waiting::acquired).hasCauseInstanceOf(InterruptedException.class);
    queue.release();

    assertThat(queue.acquire(new Object(), true, 0)).isTrue();
    queue.release();
    assertThat(order).isEmpty();
  }

  private Pending enqueue(String name, boolean background, Object ticket) throws Exception {
    var entered = new CountDownLatch(1);
    var result = new FutureTask<>(() -> {
      // 在同一监视器内发信号，下一次入队、提升或释放必须等本次 acquire 进入等待。
      synchronized (queue) {
        entered.countDown();
        if (!queue.acquire(ticket, background, 5_000)) return false;
      }
      try {
        order.add(name);
        return true;
      } finally {
        queue.release();
      }
    });
    var thread = Thread.startVirtualThread(result);
    assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
    return new Pending(thread, result);
  }

  private record Pending(Thread thread, FutureTask<Boolean> result) {
    boolean acquired() throws Exception {
      return result.get(2, TimeUnit.SECONDS);
    }
  }
}
