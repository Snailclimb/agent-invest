package com.agentinvest.agent.infrastructure.agentscope;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Configures the shared execution budget for supplemental agents. */
@Component
@ConfigurationProperties(prefix = "app.agent.supplemental")
public class SupplementalAgentProperties {

    private int maxConcurrency = 2;
    private Duration timeout = Duration.ofMinutes(8);

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public void setMaxConcurrency(int maxConcurrency) {
        if (maxConcurrency < 1 || maxConcurrency > 2) {
            throw new IllegalArgumentException("supplemental max concurrency must be between 1 and 2");
        }
        this.maxConcurrency = maxConcurrency;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("supplemental timeout must be positive");
        }
        this.timeout = timeout;
    }
}
