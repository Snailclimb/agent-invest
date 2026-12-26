package com.agentinvest.analysis;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 单实例股票分析容量；与用户次数准入、Provider 隔离仓分别配置。 */
@Component
@ConfigurationProperties(prefix = "app.analysis.capacity")
public class AnalysisCapacityProperties {

    private int maxConcurrent = 2;
    private int queueCapacity = 4;
    private Duration queueTimeout = Duration.ofSeconds(30);

    public int getMaxConcurrent() {
        return maxConcurrent;
    }

    public void setMaxConcurrent(int maxConcurrent) {
        if (maxConcurrent < 1 || maxConcurrent > 64) {
            throw new IllegalArgumentException("analysis max-concurrent must be between 1 and 64");
        }
        this.maxConcurrent = maxConcurrent;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public void setQueueCapacity(int queueCapacity) {
        if (queueCapacity < 0 || queueCapacity > 1000) {
            throw new IllegalArgumentException("analysis queue-capacity must be between 0 and 1000");
        }
        this.queueCapacity = queueCapacity;
    }

    public Duration getQueueTimeout() {
        return queueTimeout;
    }

    public void setQueueTimeout(Duration queueTimeout) {
        if (queueTimeout == null || queueTimeout.isZero() || queueTimeout.isNegative()
                || queueTimeout.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("analysis queue-timeout must be positive and at most 1h");
        }
        this.queueTimeout = queueTimeout;
    }
}
