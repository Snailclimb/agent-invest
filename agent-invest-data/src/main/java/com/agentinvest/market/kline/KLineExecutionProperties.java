package com.agentinvest.market.kline;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "app.kline-execution")
public class KLineExecutionProperties {
    private Duration fetchBudget = Duration.ofSeconds(10);
    private int workers = 2;
    private int queueCapacity = 16;
    private AdmissionRetry admissionRetry = new AdmissionRetry();

    @Data
    public static class AdmissionRetry {
        private boolean enabled;
        private int maxAttempts = 2;
        private Duration maxTotalWait = Duration.ofSeconds(2);
        private Duration minRequestBudget = Duration.ofSeconds(1);
    }

    public void validate() {
        if (admissionRetry == null || admissionRetry.maxAttempts < 0 || admissionRetry.maxAttempts > 4
                || admissionRetry.maxTotalWait == null || admissionRetry.maxTotalWait.isNegative()
                || admissionRetry.maxTotalWait.compareTo(Duration.ofSeconds(5)) > 0
                || admissionRetry.minRequestBudget == null || !admissionRetry.minRequestBudget.isPositive()
                || admissionRetry.minRequestBudget.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("Invalid K-line admission retry bounds");
        }
        if (fetchBudget == null || fetchBudget.compareTo(Duration.ofMillis(100)) < 0
                || fetchBudget.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("K-line fetch budget must be between 100ms and 30s");
        }
        if (workers < 1 || workers > 8 || queueCapacity < 1 || queueCapacity > 128) {
            throw new IllegalArgumentException("K-line workers must be 1..8 and queue capacity 1..128");
        }
    }
}
