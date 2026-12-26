package com.agentinvest.research.workbench;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ResearchWorkbenchPropertiesTest {

  @Test
  void validation_rejectsNonPositiveLimits() {
    ResearchWorkbenchProperties properties = new ResearchWorkbenchProperties();
    properties.setMaxFinancialPeriods(0);
    properties.setMaxOwnershipPeriods(-1);
    properties.setMaxEventItemsPerType(0);

    try (var factory = Validation.buildDefaultValidatorFactory()) {
      assertThat(factory.getValidator().validate(properties)).hasSize(3);
    }
  }
}
