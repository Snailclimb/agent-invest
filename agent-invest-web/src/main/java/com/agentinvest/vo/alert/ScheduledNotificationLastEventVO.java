package com.agentinvest.vo.alert;

import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ScheduledNotificationLastEventVO {

    private Long id;
    private String title;
    private Boolean delivered;
    private LocalDateTime deliveredAt;
    private LocalDateTime createdAt;
}
