package com.agentinvest.form.alert;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AlertDraftFromWatchPointForm {

    @NotBlank(message = "股票代码不能为空")
    private String stockCode;

    private String stockName;

    @NotBlank(message = "观察点不能为空")
    private String watchPoint;
}
