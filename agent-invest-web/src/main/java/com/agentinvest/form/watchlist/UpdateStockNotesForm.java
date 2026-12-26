package com.agentinvest.form.watchlist;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 更新股票备注请求表单
 */
@Data
public class UpdateStockNotesForm {
    
    @NotBlank(message = "备注不能为空")
    private String notes;
}
