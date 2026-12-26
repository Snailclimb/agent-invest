package com.agentinvest.vo.alert;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class AlertRuleVO {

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
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
