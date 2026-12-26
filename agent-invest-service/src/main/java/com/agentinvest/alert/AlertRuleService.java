package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.alert.mapper.AlertRuleMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Service
public class AlertRuleService extends ServiceImpl<AlertRuleMapper, AlertRuleEntity> {

    public boolean markTriggeredIfEligible(AlertRuleEntity rule, BigDecimal currentValue, LocalDateTime now) {
        if (rule.getUpdatedAt() == null) {
            throw new IllegalArgumentException("rule.updatedAt must not be null when claiming an alert trigger");
        }
        boolean repeatable = Boolean.TRUE.equals(rule.getRepeatable());
        int cooldown = rule.getCooldownMinutes() == null
                ? AlertRuleEntity.DEFAULT_COOLDOWN_MINUTES
                : Math.max(rule.getCooldownMinutes(), 1);
        LocalDateTime cooldownBoundary = now.minusMinutes(cooldown);

        LambdaUpdateWrapper<AlertRuleEntity> wrapper = new LambdaUpdateWrapper<AlertRuleEntity>()
                .eq(AlertRuleEntity::getId, rule.getId())
                .eq(AlertRuleEntity::getEnabled, true)
                .and(w -> w.isNull(AlertRuleEntity::getExpireAt).or().gt(AlertRuleEntity::getExpireAt, now))
                .set(AlertRuleEntity::getTriggered, !repeatable)
                .set(AlertRuleEntity::getTriggeredAt, now)
                .set(AlertRuleEntity::getTriggeredValue, currentValue)
                .set(AlertRuleEntity::getUpdatedAt, now);

        wrapper.eq(AlertRuleEntity::getUpdatedAt, rule.getUpdatedAt());

        if (repeatable) {
            wrapper.and(w -> w.isNull(AlertRuleEntity::getTriggeredAt)
                    .or()
                    .le(AlertRuleEntity::getTriggeredAt, cooldownBoundary));
        } else {
            wrapper.and(w -> w.isNull(AlertRuleEntity::getTriggered)
                    .or()
                    .eq(AlertRuleEntity::getTriggered, false));
        }
        return update(wrapper);
    }
}
