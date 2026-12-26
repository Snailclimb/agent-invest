package com.agentinvest.research.workbench;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/** 个股研究工作台配置。 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "app.research.workbench")
public class ResearchWorkbenchProperties {

  private Duration quoteTimeout = Duration.ofSeconds(8);
  private Duration eastmoneyTimeout = Duration.ofSeconds(18);
  private Duration cninfoTimeout = Duration.ofSeconds(12);
  private Duration requestTimeout = Duration.ofSeconds(20);

  @NotNull
  private Duration maxInflightDuration = Duration.ofMinutes(2);

  @Min(1)
  private int maxFinancialPeriods = 12;

  @Min(1)
  private int maxOwnershipPeriods = 12;

  @Min(1)
  private int maxEventItemsPerType = 20;

  @AssertTrue(message = "maxInflightDuration 必须大于 0")
  public boolean isMaxInflightDurationPositive() {
    return maxInflightDuration != null && !maxInflightDuration.isZero()
        && !maxInflightDuration.isNegative();
  }
}
