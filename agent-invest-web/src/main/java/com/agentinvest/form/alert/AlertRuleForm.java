package com.agentinvest.form.alert;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class AlertRuleForm {

    @NotBlank(message = "股票代码不能为空")
    private String stockCode;

    private String stockName;

    /**
     * 第一阶段支持 PRICE，后续扩展 TECHNICAL / SENTIMENT。
     */
    private String ruleType;

    @NotBlank(message = "触发条件不能为空")
    private String conditionType;

    @DecimalMin(value = "0.000001", message = "目标值必须大于 0")
    private BigDecimal targetValue;

    private Boolean enabled;
    private Boolean repeatable;
    private Integer cooldownMinutes;
    private String remark;
    private LocalDateTime expireAt;
}
