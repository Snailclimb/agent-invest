package com.agentinvest.form.watchlist;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/**
 * 股票排序请求表单
 */
@Data
public class ReorderStocksForm {
    
    @NotEmpty(message = "排序列表不能为空")
    private List<Long> stockIds;
}
