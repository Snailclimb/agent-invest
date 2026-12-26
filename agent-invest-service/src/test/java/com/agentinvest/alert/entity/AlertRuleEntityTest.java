package com.agentinvest.alert.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AlertRuleEntity — 触发资格判断")
class AlertRuleEntityTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2025, 5, 7, 10, 0);

    private AlertRuleEntity enabledRule() {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setEnabled(true);
        rule.setRepeatable(false);
        rule.setTriggered(false);
        return rule;
    }

    @Nested
    @DisplayName("isEligibleToTrigger(LocalDateTime)")
    class IsEligibleToTriggerTests {

        @Test
        @DisplayName("启用且未触发的规则具备触发资格")
        void enabledUntriggeredRule_isEligible() {
            AlertRuleEntity rule = enabledRule();
            assertThat(rule.isEligibleToTrigger(NOW)).isTrue();
        }

        @Test
        @DisplayName("禁用的规则不具备触发资格")
        void disabledRule_isNotEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setEnabled(false);
            assertThat(rule.isEligibleToTrigger(NOW)).isFalse();
        }

        @Test
        @DisplayName("已过期的规则不具备触发资格")
        void expiredRule_isNotEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setExpireAt(NOW.minusSeconds(1));

            assertThat(rule.isEligibleToTrigger(NOW)).isFalse();
        }

        @Test
        @DisplayName("一次性规则触发后不再具备触发资格")
        void oneShotRule_afterTrigger_isNotEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(false);
            rule.setTriggered(true);
            assertThat(rule.isEligibleToTrigger(NOW)).isFalse();
        }

        @Test
        @DisplayName("可重复规则在冷却期内不具备触发资格")
        void repeatableRule_withinCooldown_isNotEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(true);
            rule.setTriggeredAt(NOW.minusMinutes(10));
            rule.setCooldownMinutes(30);
            assertThat(rule.isEligibleToTrigger(NOW)).isFalse();
        }

        @Test
        @DisplayName("可重复规则冷却结束后恢复触发资格")
        void repeatableRule_afterCooldown_isEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(true);
            rule.setTriggeredAt(NOW.minusMinutes(31));
            rule.setCooldownMinutes(30);
            assertThat(rule.isEligibleToTrigger(NOW)).isTrue();
        }

        @Test
        @DisplayName("可重复规则冷却边界：触发时刻 + 冷却时长恰好等于现在时恢复触发资格")
        void repeatableRule_atCooldownBoundary_isEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(true);
            rule.setTriggeredAt(NOW.minusMinutes(30));
            rule.setCooldownMinutes(30);
            // plusMinutes(30) 后等于 NOW，isAfter 返回 false（严格大于），故恢复资格
            assertThat(rule.isEligibleToTrigger(NOW)).isTrue();
        }

        @Test
        @DisplayName("可重复规则冷却边界：差一分钟到冷却结束时仍冷却中")
        void repeatableRule_justBeforeCooldownEnd_isNotEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(true);
            rule.setTriggeredAt(NOW.minusMinutes(29));
            rule.setCooldownMinutes(30);
            // plusMinutes(30) 后 = NOW + 1min，isAfter(NOW) 为 true，故 !true = false
            assertThat(rule.isEligibleToTrigger(NOW)).isFalse();
        }

        @Test
        @DisplayName("cooldownMinutes 为 null 时使用默认 30 分钟冷却")
        void repeatableRule_nullCooldown_usesDefault30Minutes() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(true);
            rule.setTriggeredAt(NOW.minusMinutes(29));
            // 默认 30 分钟，29 分钟还在冷却内
            assertThat(rule.isEligibleToTrigger(NOW)).isFalse();
        }

        @Test
        @DisplayName("cooldownMinutes 小于 1 时按 1 分钟兜底")
        void repeatableRule_invalidCooldown_clampedToOneMinute() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(true);
            rule.setTriggeredAt(NOW.minusMinutes(2));
            rule.setCooldownMinutes(0);
            // Math.max(0, 1) = 1，2 分钟前已超过 1 分钟冷却
            assertThat(rule.isEligibleToTrigger(NOW)).isTrue();
        }

        @Test
        @DisplayName("可重复规则从未触发过时具备触发资格")
        void repeatableRule_neverTriggered_isEligible() {
            AlertRuleEntity rule = enabledRule();
            rule.setRepeatable(true);
            rule.setTriggeredAt(null);
            assertThat(rule.isEligibleToTrigger(NOW)).isTrue();
        }

        @Test
        @DisplayName("triggeredValue 不影响资格判断（仅作为触发时记录）")
        void triggeredValue_doesNotAffectEligibility() {
            AlertRuleEntity rule = enabledRule();
            rule.setTriggeredValue(new BigDecimal("12.34"));
            assertThat(rule.isEligibleToTrigger(NOW)).isTrue();
        }
    }
}
