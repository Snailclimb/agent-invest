package com.agentinvest.form.watchlist;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class UpdateStockPositionForm {

    @Positive(message = "成本价必须大于 0")
    @Digits(integer = 8, fraction = 4, message = "成本价格式不正确，最多 8 位整数和 4 位小数")
    private BigDecimal costPrice;

    @Positive(message = "持仓量必须大于 0")
    private Long volume;

    @AssertTrue(message = "成本价和持仓量必须同时填写或同时清空")
    public boolean isPositionPairValid() {
        return (costPrice == null && volume == null)
                || (costPrice != null && volume != null);
    }
}
