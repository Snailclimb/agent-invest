package com.agentinvest.alert.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("alert_rule")
public class AlertRuleEntity {

    public static final int DEFAULT_COOLDOWN_MINUTES = 30;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String stockCode;
    private String stockName;
    private String ruleType;
    private String conditionType;
    private BigDecimal targetValue;
    private Boolean enabled;
    private Boolean triggered;
    private LocalDateTime triggeredAt;
    private BigDecimal triggeredValue;
    private Boolean repeatable;
    private Integer cooldownMinutes;
    private String remark;
    private LocalDateTime expireAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    /**
     * 判断规则当前是否具备触发资格：未启用、已触发（一次性规则）、冷却中（可重复规则）都会返回 false。
     * 调度扫描和触发落库两处共用同一份逻辑，避免双份 switch 漂移。
     */
    public boolean isEligibleToTrigger(LocalDateTime now) {
        if (!Boolean.TRUE.equals(enabled)) {
            return false;
        }
        if (expireAt != null && !expireAt.isAfter(now)) {
            return false;
        }
        boolean isRepeatable = Boolean.TRUE.equals(repeatable);
        if (!isRepeatable && Boolean.TRUE.equals(triggered)) {
            return false;
        }
        if (isRepeatable && triggeredAt != null) {
            int cooldown = cooldownMinutes == null ? DEFAULT_COOLDOWN_MINUTES : Math.max(cooldownMinutes, 1);
            return !triggeredAt.plusMinutes(cooldown).isAfter(now);
        }
        return true;
    }
}
