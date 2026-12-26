package com.agentinvest.form.alert;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ToggleScheduledNotificationForm {

    @NotNull(message = "启用状态不能为空")
    private Boolean enabled;
}
