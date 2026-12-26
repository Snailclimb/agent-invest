package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;

import java.math.BigDecimal;

public final class TechnicalTriggerEvaluator {

    private TechnicalTriggerEvaluator() {}

    public static boolean shouldTrigger(AlertRuleEntity rule, IndicatorSnapshot current, IndicatorSnapshot previous) {
        if (rule.getConditionType() == null) {
            return false;
        }
        double threshold = resolveThreshold(rule);
        return switch (rule.getConditionType()) {
            case AlertMonitorService.CONDITION_RSI_OVERBOUGHT -> current.rsi6() != null
                    && current.rsi6().compareTo(BigDecimal.valueOf(threshold)) >= 0;
            case AlertMonitorService.CONDITION_RSI_OVERSOLD -> current.rsi6() != null
                    && current.rsi6().compareTo(BigDecimal.valueOf(threshold)) <= 0;
            case AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS -> previous != null
                    && previous.macdDif() != null && previous.macdDea() != null
                    && current.macdDif() != null && current.macdDea() != null
                    && previous.macdDif().compareTo(previous.macdDea()) <= 0
                    && current.macdDif().compareTo(current.macdDea()) > 0;
            case AlertMonitorService.CONDITION_MACD_DEATH_CROSS -> previous != null
                    && previous.macdDif() != null && previous.macdDea() != null
                    && current.macdDif() != null && current.macdDea() != null
                    && previous.macdDif().compareTo(previous.macdDea()) >= 0
                    && current.macdDif().compareTo(current.macdDea()) < 0;
            case AlertMonitorService.CONDITION_MA5_CROSS_MA10_UP -> previous != null
                    && previous.ma5() != null && previous.ma10() != null
                    && current.ma5() != null && current.ma10() != null
                    && previous.ma5().compareTo(previous.ma10()) <= 0
                    && current.ma5().compareTo(current.ma10()) > 0;
            case AlertMonitorService.CONDITION_MA5_CROSS_MA10_DOWN -> previous != null
                    && previous.ma5() != null && previous.ma10() != null
                    && current.ma5() != null && current.ma10() != null
                    && previous.ma5().compareTo(previous.ma10()) >= 0
                    && current.ma5().compareTo(current.ma10()) < 0;
            case AlertMonitorService.CONDITION_KDJ_GOLDEN_CROSS -> previous != null
                    && previous.kdjK() != null && previous.kdjD() != null
                    && current.kdjK() != null && current.kdjD() != null
                    && previous.kdjK().compareTo(previous.kdjD()) <= 0
                    && current.kdjK().compareTo(current.kdjD()) > 0;
            case AlertMonitorService.CONDITION_KDJ_DEATH_CROSS -> previous != null
                    && previous.kdjK() != null && previous.kdjD() != null
                    && current.kdjK() != null && current.kdjD() != null
                    && previous.kdjK().compareTo(previous.kdjD()) >= 0
                    && current.kdjK().compareTo(current.kdjD()) < 0;
            case AlertMonitorService.CONDITION_KDJ_OVERBOUGHT -> current.kdjK() != null
                    && current.kdjK().compareTo(BigDecimal.valueOf(threshold)) >= 0;
            case AlertMonitorService.CONDITION_KDJ_OVERSOLD -> current.kdjK() != null
                    && current.kdjK().compareTo(BigDecimal.valueOf(threshold)) <= 0;
            case AlertMonitorService.CONDITION_BOLL_UPPER_TOUCH -> current.bollUpper() != null
                    && current.close() != null
                    && current.close().compareTo(current.bollUpper().multiply(BigDecimal.valueOf(0.995))) >= 0;
            case AlertMonitorService.CONDITION_BOLL_LOWER_TOUCH -> current.bollLower() != null
                    && current.close() != null
                    && current.close().compareTo(current.bollLower().multiply(BigDecimal.valueOf(1.005))) <= 0;
            case AlertMonitorService.CONDITION_BOLL_BREAK_UPPER -> current.bollUpper() != null
                    && current.close() != null
                    && current.close().compareTo(current.bollUpper()) > 0;
            case AlertMonitorService.CONDITION_BOLL_BREAK_LOWER -> current.bollLower() != null
                    && current.close() != null
                    && current.close().compareTo(current.bollLower()) < 0;
            default -> false;
        };
    }

    public static double resolveThreshold(AlertRuleEntity rule) {
        if (rule.getTargetValue() != null) {
            return rule.getTargetValue().doubleValue();
        }
        return switch (rule.getConditionType()) {
            case AlertMonitorService.CONDITION_RSI_OVERBOUGHT -> 70D;
            case AlertMonitorService.CONDITION_RSI_OVERSOLD -> 30D;
            case AlertMonitorService.CONDITION_KDJ_OVERBOUGHT -> 80D;
            case AlertMonitorService.CONDITION_KDJ_OVERSOLD -> 20D;
            default -> 0D;
        };
    }

    public static BigDecimal resolveCurrentValue(String conditionType, IndicatorSnapshot current) {
        return switch (conditionType) {
            case AlertMonitorService.CONDITION_RSI_OVERBOUGHT, AlertMonitorService.CONDITION_RSI_OVERSOLD -> current.rsi6();
            case AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS, AlertMonitorService.CONDITION_MACD_DEATH_CROSS -> current.macdDif();
            case AlertMonitorService.CONDITION_MA5_CROSS_MA10_UP, AlertMonitorService.CONDITION_MA5_CROSS_MA10_DOWN -> current.ma5();
            case AlertMonitorService.CONDITION_KDJ_GOLDEN_CROSS, AlertMonitorService.CONDITION_KDJ_DEATH_CROSS,
                 AlertMonitorService.CONDITION_KDJ_OVERBOUGHT, AlertMonitorService.CONDITION_KDJ_OVERSOLD -> current.kdjK();
            case AlertMonitorService.CONDITION_BOLL_UPPER_TOUCH, AlertMonitorService.CONDITION_BOLL_BREAK_UPPER -> current.close();
            case AlertMonitorService.CONDITION_BOLL_LOWER_TOUCH, AlertMonitorService.CONDITION_BOLL_BREAK_LOWER -> current.close();
            default -> null;
        };
    }
}
