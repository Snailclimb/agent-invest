package com.agentinvest.form.watchlist;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("UpdateStockPositionForm")
class UpdateStockPositionFormTest {

    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    @DisplayName("成本价和持仓量同时为空时允许清空持仓")
    void allowsClearingPosition() {
        assertThat(validator.validate(new UpdateStockPositionForm())).isEmpty();
    }

    @Test
    @DisplayName("只填写一个字段时拒绝请求")
    void rejectsPartialPosition() {
        UpdateStockPositionForm onlyCost = new UpdateStockPositionForm();
        onlyCost.setCostPrice(new BigDecimal("10.50"));
        UpdateStockPositionForm onlyVolume = new UpdateStockPositionForm();
        onlyVolume.setVolume(100L);

        assertThat(validator.validate(onlyCost)).isNotEmpty();
        assertThat(validator.validate(onlyVolume)).isNotEmpty();
    }

    @Test
    @DisplayName("非正数和超过数据库四位小数精度的成本价会被拒绝")
    void rejectsInvalidValuesAndPrecision() {
        UpdateStockPositionForm zeroCost = position("0", 100L);
        UpdateStockPositionForm zeroVolume = position("10.50", 0L);
        UpdateStockPositionForm excessiveScale = position("10.12345", 100L);

        assertThat(validator.validate(zeroCost)).isNotEmpty();
        assertThat(validator.validate(zeroVolume)).isNotEmpty();
        assertThat(validator.validate(excessiveScale)).isNotEmpty();
    }

    @Test
    @DisplayName("正成本价和正持仓量组成的完整持仓通过校验")
    void acceptsCompletePosition() {
        assertThat(validator.validate(position("10.1234", 100L))).isEmpty();
    }

    private UpdateStockPositionForm position(String costPrice, Long volume) {
        UpdateStockPositionForm form = new UpdateStockPositionForm();
        form.setCostPrice(new BigDecimal(costPrice));
        form.setVolume(volume);
        return form;
    }
}
