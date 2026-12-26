package com.agentinvest.portfolio;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/** 持仓风险指标的数据加载配置。 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "app.portfolio.risk")
public class PortfolioRiskProperties {

    @Min(1)
    private int maxConcurrency = 4;

    @Min(0)
    private int queueCapacity = 64;

    @NotNull
    private Duration requestTimeout = Duration.ofSeconds(12);

    @AssertTrue(message = "requestTimeout 必须大于 0")
    public boolean isRequestTimeoutPositive() {
        return requestTimeout != null
                && !requestTimeout.isZero()
                && !requestTimeout.isNegative();
    }
}
