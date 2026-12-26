package com.agentinvest.form.prompt;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CreateVersionForm {
    @NotBlank(message = "agentRole 不能为空")
    private String agentRole;
    @NotBlank(message = "name 不能为空")
    private String name;
    @NotBlank(message = "content 不能为空")
    private String content;
    private String description;
    private Boolean activateNow;
}
