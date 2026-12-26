package com.agentinvest.form.watchlist;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 创建自选股分组请求表单
 */
@Data
public class CreateGroupForm {
    
    @NotBlank(message = "分组名称不能为空")
    private String groupName;
}
