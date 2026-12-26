package com.agentinvest.alert.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("alert_event")
public class AlertEventEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ruleId;
    private Long userId;
    private String stockCode;
    private String stockName;
    private String ruleType;
    private String title;
    private String message;
    private BigDecimal currentValue;
    private BigDecimal thresholdValue;
    private String severity;
    private Boolean initialDeliveryPending;
    private Boolean delivered;
    private LocalDateTime deliveredAt;
    private Boolean deliveryRetryable;
    private Integer deliveryRetryCount;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime nextDeliveryRetryAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
