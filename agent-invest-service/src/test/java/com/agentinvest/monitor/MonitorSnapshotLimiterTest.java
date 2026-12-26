package com.agentinvest.monitor;

import com.agentinvest.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class MonitorSnapshotLimiterTest {
    @Test
    void budgetIsPerUserAndRecoversWithoutExternalStore() {
        var nanos = new AtomicLong();
        var limiter = new MonitorSnapshotLimiter(2, nanos::get);
        limiter.admit(1); limiter.admit(1);
        assertThrows(BusinessException.class, () -> limiter.admit(1));
        assertDoesNotThrow(() -> limiter.admit(2));
        nanos.set(Duration.ofMinutes(1).toNanos());
        assertDoesNotThrow(() -> limiter.admit(1));
    }
}
