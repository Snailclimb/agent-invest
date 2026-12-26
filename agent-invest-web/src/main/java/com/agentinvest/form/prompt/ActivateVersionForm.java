package com.agentinvest.form.prompt;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ActivateVersionForm {
    @NotBlank(message = "agentRole 不能为空")
    private String agentRole;
    @NotNull(message = "version 不能为空")
    private Integer version;
}
