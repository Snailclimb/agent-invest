package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TechnicalTriggerEvaluatorTest {

    @Test
    void appliesDefaultAndCustomThresholds() {
        AlertRuleEntity rsiOverbought = rule(AlertMonitorService.CONDITION_RSI_OVERBOUGHT, null);
        AlertRuleEntity kdjOversold = rule(AlertMonitorService.CONDITION_KDJ_OVERSOLD, "25");

        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rsiOverbought, snapshot(null, null, "70", null, null, null, null, null, null, null), null))
                .isTrue();
        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                kdjOversold, snapshot(null, null, null, null, null, "24", "30", null, null, null), null))
                .isTrue();
        assertThat(TechnicalTriggerEvaluator.resolveThreshold(rsiOverbought)).isEqualTo(70D);
        assertThat(TechnicalTriggerEvaluator.resolveThreshold(kdjOversold)).isEqualTo(25D);
    }

    @Test
    void detectsMacdMovingAverageAndKdjCrosses() {
        IndicatorSnapshot previous = snapshot("0", "1", null, "9", "10", "20", "30", null, null, null);
        IndicatorSnapshot current = snapshot("2", "1", null, "11", "10", "40", "30", null, null, null);

        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rule(AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS, null), current, previous)).isTrue();
        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rule(AlertMonitorService.CONDITION_MA5_CROSS_MA10_UP, null), current, previous)).isTrue();
        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rule(AlertMonitorService.CONDITION_KDJ_GOLDEN_CROSS, null), current, previous)).isTrue();
    }

    @Test
    void crossConditionsRejectMissingPreviousSnapshotOrMissingValues() {
        AlertRuleEntity rule = rule(AlertMonitorService.CONDITION_MACD_DEATH_CROSS, null);
        IndicatorSnapshot current = snapshot("0", "1", null, null, null, null, null, null, null, null);
        IndicatorSnapshot incompletePrevious = snapshot("2", null, null, null, null, null, null, null, null, null);

        assertThat(TechnicalTriggerEvaluator.shouldTrigger(rule, current, null)).isFalse();
        assertThat(TechnicalTriggerEvaluator.shouldTrigger(rule, current, incompletePrevious)).isFalse();
    }

    @Test
    void distinguishesBollingerTouchesFromBreaksAtTheirBoundaries() {
        IndicatorSnapshot upperTouch = snapshot(null, null, null, null, null, null, null, "110", "90", "109.45");
        IndicatorSnapshot upperBreak = snapshot(null, null, null, null, null, null, null, "110", "90", "110.01");
        IndicatorSnapshot lowerTouch = snapshot(null, null, null, null, null, null, null, "110", "90", "90.45");
        IndicatorSnapshot lowerBreak = snapshot(null, null, null, null, null, null, null, "110", "90", "89.99");

        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rule(AlertMonitorService.CONDITION_BOLL_UPPER_TOUCH, null), upperTouch, null)).isTrue();
        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rule(AlertMonitorService.CONDITION_BOLL_BREAK_UPPER, null), upperBreak, null)).isTrue();
        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rule(AlertMonitorService.CONDITION_BOLL_LOWER_TOUCH, null), lowerTouch, null)).isTrue();
        assertThat(TechnicalTriggerEvaluator.shouldTrigger(
                rule(AlertMonitorService.CONDITION_BOLL_BREAK_LOWER, null), lowerBreak, null)).isTrue();
    }

    @Test
    void resolvesPersistedValuesForEachIndicatorFamily() {
        IndicatorSnapshot snapshot = snapshot("2", "1", "70", "11", "10", "40", "30", "110", "90", "105");

        assertThat(TechnicalTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_RSI_OVERBOUGHT, snapshot)).isEqualByComparingTo("70");
        assertThat(TechnicalTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS, snapshot)).isEqualByComparingTo("2");
        assertThat(TechnicalTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_MA5_CROSS_MA10_UP, snapshot)).isEqualByComparingTo("11");
        assertThat(TechnicalTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_KDJ_GOLDEN_CROSS, snapshot)).isEqualByComparingTo("40");
        assertThat(TechnicalTriggerEvaluator.resolveCurrentValue(
                AlertMonitorService.CONDITION_BOLL_BREAK_UPPER, snapshot)).isEqualByComparingTo("105");
    }

    private AlertRuleEntity rule(String conditionType, String targetValue) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setConditionType(conditionType);
        rule.setTargetValue(decimal(targetValue));
        return rule;
    }

    private IndicatorSnapshot snapshot(
            String macdDif,
            String macdDea,
            String rsi6,
            String ma5,
            String ma10,
            String kdjK,
            String kdjD,
            String bollUpper,
            String bollLower,
            String close) {
        return new IndicatorSnapshot(
                decimal(macdDif),
                decimal(macdDea),
                decimal(rsi6),
                decimal(ma5),
                decimal(ma10),
                decimal(kdjK),
                decimal(kdjD),
                null,
                decimal(bollUpper),
                null,
                decimal(bollLower),
                decimal(close)
        );
    }

    private BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }
}
