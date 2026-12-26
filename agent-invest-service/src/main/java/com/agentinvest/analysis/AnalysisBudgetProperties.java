package com.agentinvest.analysis;

import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.analysis.budget")
public class AnalysisBudgetProperties {
    private Duration timeout = Duration.ofMinutes(12);
    private int maxModelCalls = 96;
    private int maxToolCalls = 128;

    public Duration getTimeout() { return timeout; }
    public int getMaxModelCalls() { return maxModelCalls; }
    public int getMaxToolCalls() { return maxToolCalls; }

    public void setTimeout(Duration timeout) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()
                || timeout.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("analysis budget timeout must be positive and <= 1h");
        }
        this.timeout = timeout;
    }

    public void setMaxModelCalls(int value) {
        validateCalls(value);
        maxModelCalls = value;
    }

    public void setMaxToolCalls(int value) {
        validateCalls(value);
        maxToolCalls = value;
    }

    private void validateCalls(int value) {
        if (value < 1 || value > 10000) throw new IllegalArgumentException("analysis call budget must be 1..10000");
    }

    public AnalysisExecutionBudget start() {
        return new AnalysisExecutionBudget(timeout, maxModelCalls, maxToolCalls);
    }
}
