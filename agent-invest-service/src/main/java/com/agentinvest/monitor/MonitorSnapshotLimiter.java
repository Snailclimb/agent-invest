package com.agentinvest.monitor;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/** Per-administrator, per-instance read budget; independent of Redis and market admission. */
@Service
public class MonitorSnapshotLimiter {
    private final Cache<Long, AtomicInteger> windows;
    private final int limit;

    @Autowired
    public MonitorSnapshotLimiter(@Value("${app.monitor.snapshot-requests-per-minute:60}") int limit) {
        this(limit, Ticker.systemTicker());
    }

    MonitorSnapshotLimiter(int limit, Ticker ticker) {
        if (limit < 1 || limit > 600) throw new IllegalArgumentException("Monitor read limit must be 1..600");
        this.limit = limit;
        windows = Caffeine.newBuilder().maximumSize(1000).expireAfterWrite(Duration.ofMinutes(1))
                .ticker(ticker).build();
    }

    public void admit(long userId) {
        int count = windows.get(userId, ignored -> new AtomicInteger()).updateAndGet(value -> Math.min(value + 1, limit + 1));
        if (count > limit) throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "监控刷新过于频繁，请稍后再试");
    }
}
