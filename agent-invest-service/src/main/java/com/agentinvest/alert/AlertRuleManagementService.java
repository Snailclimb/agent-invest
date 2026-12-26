package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Owns alert-rule validation, normalization and state changes. */
@Service
@RequiredArgsConstructor
public class AlertRuleManagementService {

    private static final Set<String> PRICE_CONDITIONS = Set.of(
            AlertMonitorService.CONDITION_ABOVE,
            AlertMonitorService.CONDITION_BELOW,
            AlertMonitorService.CONDITION_CROSS_UP,
            AlertMonitorService.CONDITION_CROSS_DOWN,
            AlertMonitorService.CONDITION_CHANGE_PERCENT_UP,
            AlertMonitorService.CONDITION_CHANGE_PERCENT_DOWN,
            AlertMonitorService.CONDITION_VOLUME_SURGE
    );
    private static final Set<String> SUPPORTED_CONDITIONS = Set.of(
            AlertMonitorService.CONDITION_ABOVE,
            AlertMonitorService.CONDITION_BELOW,
            AlertMonitorService.CONDITION_CROSS_UP,
            AlertMonitorService.CONDITION_CROSS_DOWN,
            AlertMonitorService.CONDITION_CHANGE_PERCENT_UP,
            AlertMonitorService.CONDITION_CHANGE_PERCENT_DOWN,
            AlertMonitorService.CONDITION_VOLUME_SURGE,
            AlertMonitorService.CONDITION_RSI_OVERBOUGHT,
            AlertMonitorService.CONDITION_RSI_OVERSOLD,
            AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS,
            AlertMonitorService.CONDITION_MACD_DEATH_CROSS,
            AlertMonitorService.CONDITION_MA5_CROSS_MA10_UP,
            AlertMonitorService.CONDITION_MA5_CROSS_MA10_DOWN,
            AlertMonitorService.CONDITION_KDJ_GOLDEN_CROSS,
            AlertMonitorService.CONDITION_KDJ_DEATH_CROSS,
            AlertMonitorService.CONDITION_KDJ_OVERBOUGHT,
            AlertMonitorService.CONDITION_KDJ_OVERSOLD,
            AlertMonitorService.CONDITION_BOLL_UPPER_TOUCH,
            AlertMonitorService.CONDITION_BOLL_LOWER_TOUCH,
            AlertMonitorService.CONDITION_BOLL_BREAK_UPPER,
            AlertMonitorService.CONDITION_BOLL_BREAK_LOWER
    );

    private final AlertRuleService alertRuleService;

    public AlertRuleEntity create(Long userId, AlertRuleCommand command) {
        AlertRuleEntity rule = new AlertRuleEntity();
        apply(rule, command);
        rule.setUserId(userId);
        rule.setTriggered(false);
        alertRuleService.save(rule);
        return rule;
    }

    public AlertRuleEntity update(Long userId, Long ruleId, AlertRuleCommand command) {
        AlertRuleEntity rule = requireOwned(userId, ruleId);
        apply(rule, command);
        alertRuleService.updateById(rule);
        return rule;
    }

    public AlertRuleEntity toggle(Long userId, Long ruleId, boolean enabled) {
        AlertRuleEntity rule = requireOwned(userId, ruleId);
        rule.setEnabled(enabled);
        alertRuleService.updateById(rule);
        return rule;
    }

    public void reset(Long userId, Long ruleId) {
        AlertRuleEntity rule = requireOwned(userId, ruleId);
        alertRuleService.update(new LambdaUpdateWrapper<AlertRuleEntity>()
                .eq(AlertRuleEntity::getId, rule.getId())
                .set(AlertRuleEntity::getTriggered, false)
                .set(AlertRuleEntity::getTriggeredAt, null)
                .set(AlertRuleEntity::getTriggeredValue, null));
    }

    public void delete(Long userId, Long ruleId) {
        alertRuleService.removeById(requireOwned(userId, ruleId).getId());
    }

    public AlertRuleEntity requireOwned(Long userId, Long ruleId) {
        AlertRuleEntity rule = alertRuleService.getById(ruleId);
        if (rule == null || !userId.equals(rule.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "预警规则不存在");
        }
        return rule;
    }

    private void apply(AlertRuleEntity rule, AlertRuleCommand command) {
        String stockCode = normalizeStockCode(command.stockCode());
        String stockName = normalize(command.stockName());
        String ruleType = normalizeRuleType(command.ruleType());
        String conditionType = normalize(command.conditionType()).toUpperCase();
        validate(ruleType, conditionType, command.targetValue());

        rule.setStockCode(stockCode);
        rule.setStockName(stockName.isBlank() ? stockCode : stockName);
        rule.setRuleType(ruleType);
        rule.setConditionType(conditionType);
        rule.setTargetValue(command.targetValue());
        rule.setEnabled(command.enabled() == null || command.enabled());
        rule.setRepeatable(Boolean.TRUE.equals(command.repeatable()));
        rule.setCooldownMinutes(command.cooldownMinutes() == null
                ? AlertRuleEntity.DEFAULT_COOLDOWN_MINUTES
                : Math.max(command.cooldownMinutes(), 1));
        rule.setRemark(command.remark());
        rule.setExpireAt(command.expireAt());
    }

    private void validate(String ruleType, String conditionType, BigDecimal targetValue) {
        if (!SUPPORTED_CONDITIONS.contains(conditionType)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的预警条件: " + conditionType);
        }
        boolean priceCondition = PRICE_CONDITIONS.contains(conditionType);
        if (AlertMonitorService.RULE_TYPE_PRICE.equals(ruleType)) {
            if (!priceCondition) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "价格预警不支持该触发条件");
            }
            if (targetValue == null) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "价格预警必须设置目标价格");
            }
            return;
        }
        if (priceCondition) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "技术指标预警不支持价格触发条件");
        }
    }

    private String normalizeRuleType(String ruleType) {
        String normalized = normalize(ruleType).toUpperCase();
        if (normalized.isBlank()) {
            return AlertMonitorService.RULE_TYPE_PRICE;
        }
        if (!AlertMonitorService.RULE_TYPE_PRICE.equals(normalized)
                && !AlertMonitorService.RULE_TYPE_TECHNICAL.equals(normalized)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的预警类型: " + ruleType);
        }
        return normalized;
    }

    private String normalizeStockCode(String stockCode) {
        String normalized = StockCodeNormalizer.normalizeStockCode(stockCode);
        if (!normalized.matches("(?:(?:sh|sz|bj)[0-9]{6}|hk[0-9]{5})")) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "股票代码格式无效");
        }
        return normalized;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    public record AlertRuleCommand(
            String stockCode,
            String stockName,
            String ruleType,
            String conditionType,
            BigDecimal targetValue,
            Boolean enabled,
            Boolean repeatable,
            Integer cooldownMinutes,
            String remark,
            LocalDateTime expireAt
    ) {}
}
