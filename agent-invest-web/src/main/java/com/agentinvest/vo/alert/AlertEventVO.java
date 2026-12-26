package com.agentinvest.vo.alert;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class AlertEventVO {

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
    private Boolean delivered;
    private String deliveryStatus;
    private LocalDateTime deliveredAt;
    private LocalDateTime createdAt;
}
