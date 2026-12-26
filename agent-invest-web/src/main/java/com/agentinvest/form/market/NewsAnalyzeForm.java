package com.agentinvest.form.market;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 快讯分析请求表单
 */
@Data
public class NewsAnalyzeForm {
    
    @NotBlank(message = "快讯标题不能为空")
    private String title;
    
    private String content;
}
