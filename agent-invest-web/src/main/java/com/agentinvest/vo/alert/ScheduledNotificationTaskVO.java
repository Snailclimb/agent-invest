package com.agentinvest.vo.alert;

import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ScheduledNotificationTaskVO {

    private String taskId;
    private String taskName;
    private String description;
    private Boolean enabled;
    private String cronExpression;
    private String timezone;
    private String scheduleText;
    private LocalDateTime nextRunAt;
    private String readinessStatus;
    private String readinessText;
    private ScheduledNotificationLastEventVO lastEvent;
}
