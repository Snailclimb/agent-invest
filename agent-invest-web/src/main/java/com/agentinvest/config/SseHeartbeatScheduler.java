package com.agentinvest.config;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 共享心跳执行器；连接关闭时取消任务并立即从队列移除。 */
@Component
public class SseHeartbeatScheduler {
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(2,
            Thread.ofPlatform().daemon(true).name("sse-heartbeat-", 0).factory());
    private final long intervalMs;
    public SseHeartbeatScheduler(@Value("${app.analysis.sse-heartbeat-ms:20000}") long intervalMs) {
        if (intervalMs < 1000) throw new IllegalArgumentException("SSE heartbeat interval must be >= 1000ms");
        this.intervalMs = intervalMs;
        scheduler.setRemoveOnCancelPolicy(true);
    }
    public ScheduledFuture<?> start(Runnable send) {
        return scheduler.scheduleWithFixedDelay(send, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }
    @PreDestroy public void close() { scheduler.shutdownNow(); }
}
