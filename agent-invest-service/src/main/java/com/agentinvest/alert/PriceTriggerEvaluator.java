package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import java.math.BigDecimal;

/**
 * 价格类预警的共享触发判断，供在线监控和历史回测复用。
 */
final class PriceTriggerEvaluator {

    private PriceTriggerEvaluator() {}

    static boolean shouldTrigger(
            AlertRuleEntity rule,
            BigDecimal currentPrice,
            BigDecimal previousPrice,
            BigDecimal changePercent,
            BigDecimal volumeRatio) {
        if (rule == null || rule.getTargetValue() == null || rule.getConditionType() == null) {
            return false;
        }

        BigDecimal target = rule.getTargetValue();
        return switch (rule.getConditionType()) {
            case AlertMonitorService.CONDITION_ABOVE -> currentPrice != null
                    && currentPrice.compareTo(target) >= 0;
            case AlertMonitorService.CONDITION_BELOW -> currentPrice != null
                    && currentPrice.compareTo(target) <= 0;
            case AlertMonitorService.CONDITION_CROSS_UP -> previousPrice != null
                    && currentPrice != null
                    && previousPrice.compareTo(target) < 0
                    && currentPrice.compareTo(target) >= 0;
            case AlertMonitorService.CONDITION_CROSS_DOWN -> previousPrice != null
                    && currentPrice != null
                    && previousPrice.compareTo(target) > 0
                    && currentPrice.compareTo(target) <= 0;
            case AlertMonitorService.CONDITION_CHANGE_PERCENT_UP -> changePercent != null
                    && changePercent.compareTo(target.abs()) >= 0;
            case AlertMonitorService.CONDITION_CHANGE_PERCENT_DOWN -> changePercent != null
                    && changePercent.compareTo(target.abs().negate()) <= 0;
            case AlertMonitorService.CONDITION_VOLUME_SURGE -> volumeRatio != null
                    && volumeRatio.compareTo(target) >= 0;
            default -> false;
        };
    }

    static BigDecimal resolveCurrentValue(
            String conditionType,
            BigDecimal currentPrice,
            BigDecimal changePercent,
            BigDecimal volumeRatio) {
        if (conditionType == null) {
            return null;
        }
        return switch (conditionType) {
            case AlertMonitorService.CONDITION_CHANGE_PERCENT_UP,
                 AlertMonitorService.CONDITION_CHANGE_PERCENT_DOWN -> changePercent;
            case AlertMonitorService.CONDITION_VOLUME_SURGE -> volumeRatio;
            case AlertMonitorService.CONDITION_ABOVE,
                 AlertMonitorService.CONDITION_BELOW,
                 AlertMonitorService.CONDITION_CROSS_UP,
                 AlertMonitorService.CONDITION_CROSS_DOWN -> currentPrice;
            default -> null;
        };
    }
}
