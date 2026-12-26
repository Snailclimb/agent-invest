package com.agentinvest.vo.alert;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class AlertRuleDraftVO {

    private String stockCode;

    private String stockName;

    private String ruleType;

    private String conditionType;

    private BigDecimal targetValue;

    private String remark;

    private String sourceText;

    private String confidence;

    private String suggestionReason;
}
