package com.agentinvest.form.analysis;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/**
 * 分析任务发起请求表单
 */
@Data
public class InitiateForm {

    /**
     * 股票代码
     */
    @NotBlank(message = "股票代码不能为空")
    private String stockCode;

    /**
     * 分析问题/查询
     */
    @NotBlank(message = "分析问题不能为空")
    private String query;

    /**
     * 策略ID（可选）
     */
    private Long strategyId;

    /**
     * 目标角色列表（可选，用于指定参与分析的 Agent 角色）
     */
    private List<String> targetRoles;
}
