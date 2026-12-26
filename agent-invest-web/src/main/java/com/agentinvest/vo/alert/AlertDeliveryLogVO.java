package com.agentinvest.vo.alert;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class AlertDeliveryLogVO {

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
    private LocalDateTime createdAt;
}
