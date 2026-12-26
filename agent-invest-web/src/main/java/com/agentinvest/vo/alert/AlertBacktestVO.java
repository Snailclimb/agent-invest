package com.agentinvest.vo.alert;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class AlertBacktestVO {

    private Boolean supported;
    private String message;
    private Integer days;
    private Integer sampleCount;
    private Integer triggerCount;
    private Map<String, BigDecimal> averageReturns;
    private List<TriggerVO> triggers;

    @Data
    @Builder
    public static class TriggerVO {
        private String date;
        private BigDecimal close;
        private BigDecimal triggerValue;
        private Map<String, BigDecimal> forwardReturns;
    }
}
