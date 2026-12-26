package com.agentinvest.alert.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("alert_delivery_log")
public class AlertDeliveryLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long eventId;
    private Long ruleId;
    private Long userId;
    private String stockCode;
    private String channelId;
    private String status;
    private Integer attempts;
    private String errorMessage;
    private LocalDateTime deliveredAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
