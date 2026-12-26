package com.agentinvest.research.workbench;

import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

/** 单通道数据源队列。各优先级按入队顺序执行，提升时排到前台队尾。 */
final class ResearchSourceQueue {
  private static final int MAX_FOREGROUND_BURST = 3;

  private final ArrayDeque<Object> foreground = new ArrayDeque<>();
  private final ArrayDeque<Object> background = new ArrayDeque<>();
  private boolean busy;
  private int foregroundBurst;

  synchronized boolean acquire(Object ticket, boolean isBackground, long waitMs)
      throws InterruptedException {
    if (Thread.interrupted()) throw new InterruptedException();
    long remaining = TimeUnit.MILLISECONDS.toNanos(waitMs);
    long deadline = System.nanoTime() + remaining;
    (isBackground ? background : foreground).addLast(ticket);
    boolean acquired = false;
    try {
      while (busy || nextTicket() != ticket) {
        if (remaining <= 0) return false;
        TimeUnit.NANOSECONDS.timedWait(this, remaining);
        if (Thread.interrupted()) throw new InterruptedException();
        remaining = deadline - System.nanoTime();
        if (remaining <= 0) return false;
      }
      if (background.peekFirst() == ticket) {
        background.removeFirst();
        foregroundBurst = 0;
      } else {
        foreground.removeFirst();
        if (!background.isEmpty()) foregroundBurst++;
      }
      busy = true;
      acquired = true;
      return true;
    } finally {
      if (!acquired) {
        // 等待期间可能已被提升，按对象标识从实际所在的队列移除。
        if (!removeBackground(ticket)) foreground.removeIf(item -> item == ticket);
        if (!busy) notifyAll();
      }
    }
  }

  synchronized void release() {
    busy = false;
    notifyAll();
  }

  synchronized void promote(Object ticket) {
    if (removeBackground(ticket)) {
      foreground.addLast(ticket);
      if (!busy) notifyAll();
    }
  }

  private Object nextTicket() {
    if (foreground.isEmpty() || foregroundBurst >= MAX_FOREGROUND_BURST) {
      return background.peekFirst();
    }
    return foreground.peekFirst();
  }

  private boolean removeBackground(Object ticket) {
    boolean removed = background.removeIf(item -> item == ticket);
    if (background.isEmpty()) foregroundBurst = 0;
    return removed;
  }
}
