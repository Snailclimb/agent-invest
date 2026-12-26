package com.agentinvest.form.watchlist;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 添加股票到分组请求表单
 */
@Data
public class AddStockForm {
    
    @NotBlank(message = "股票代码不能为空")
    private String stockCode;
    
    /**
     * 股票名称（允许为空，服务层会做名称兜底）
     */
    private String stockName;
}
