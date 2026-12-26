package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PriceTriggerEvaluatorTest {

    @Test
    void evaluatesPriceLevelAndCrossConditions() {
        assertThat(shouldTrigger(AlertMonitorService.CONDITION_ABOVE, "100", "101", null, null, null))
                .isTrue();
        assertThat(shouldTrigger(AlertMonitorService.CONDITION_BELOW, "100", "99", null, null, null))
                .isTrue();
        assertThat(shouldTrigger(AlertMonitorService.CONDITION_CROSS_UP, "100", "100", "99", null, null))
                .isTrue();
        assertThat(shouldTrigger(AlertMonitorService.CONDITION_CROSS_DOWN, "100", "100", "101", null, null))
                .isTrue();
        assertThat(shouldTrigger(AlertMonitorService.CONDITION_CROSS_UP, "100", "101", null, null, null))
                .isFalse();
    }

    @Test
    void evaluatesPercentAndVolumeConditionsWithTheSameSemanticsAsLiveMonitoring() {
        assertThat(shouldTrigger(
                AlertMonitorService.CONDITION_CHANGE_PERCENT_UP, "3", "100", null, "3.1", null))
                .isTrue();
        assertThat(shouldTrigger(
                AlertMonitorService.CONDITION_CHANGE_PERCENT_DOWN, "3", "100", null, "-3.1", null))
                .isTrue();
        assertThat(shouldTrigger(
                AlertMonitorService.CONDITION_VOLUME_SURGE, "2", "100", null, null, "2.1"))
                .isTrue();
    }

    @Test
    void resolvesTheValueThatIsPersistedForEachPriceCondition() {
        assertThat(PriceTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_ABOVE, decimal("100"), decimal("3"), decimal("2")))
                .isEqualByComparingTo("100");
        assertThat(PriceTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_CHANGE_PERCENT_DOWN,
                decimal("100"), decimal("-3"), decimal("2")))
                .isEqualByComparingTo("-3");
        assertThat(PriceTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_VOLUME_SURGE,
                decimal("100"), decimal("3"), decimal("2")))
                .isEqualByComparingTo("2");
    }

    @Test
    void rejectsIncompleteOrUnsupportedInputs() {
        AlertRuleEntity missingTarget = rule(AlertMonitorService.CONDITION_ABOVE, null);
        assertThat(PriceTriggerEvaluator.shouldTrigger(
                missingTarget, decimal("100"), null, null, null)).isFalse();
        assertThat(PriceTriggerEvaluator.shouldTrigger(
                rule("UNKNOWN", "100"), decimal("100"), null, null, null)).isFalse();
        assertThat(PriceTriggerEvaluator.resolveCurrentValue("UNKNOWN", decimal("100"), null, null))
                .isNull();
    }

    private boolean shouldTrigger(
            String conditionType,
            String target,
            String currentPrice,
            String previousPrice,
            String changePercent,
            String volumeRatio) {
        return PriceTriggerEvaluator.shouldTrigger(
                rule(conditionType, target),
                decimal(currentPrice),
                decimal(previousPrice),
                decimal(changePercent),
                decimal(volumeRatio)
        );
    }

    private AlertRuleEntity rule(String conditionType, String target) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setConditionType(conditionType);
        rule.setTargetValue(decimal(target));
        return rule;
    }

    private BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }
}
