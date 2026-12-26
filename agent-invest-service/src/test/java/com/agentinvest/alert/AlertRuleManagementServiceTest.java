package com.agentinvest.alert;

import com.agentinvest.alert.AlertRuleManagementService.AlertRuleCommand;
import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.common.exception.BusinessException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AlertRuleManagementServiceTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"600519", "600519.SH", " SH600519 "})
    void createStoresCanonicalStockCode(String code) {
        AlertRuleEntity rule = new AlertRuleManagementService(alertRuleService).create(42L,
                new AlertRuleCommand(code, "", "PRICE", "ABOVE", BigDecimal.TEN,
                        null, null, null, null, null));
        assertThat(rule.getStockCode()).isEqualTo("sh600519");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "garbage", "600519;", "sh123", "test.sh"})
    void createRejectsUnrecognizedStockCode(String code) {
        assertThatThrownBy(() -> new AlertRuleManagementService(alertRuleService).create(42L,
                new AlertRuleCommand(code, "", "PRICE", "ABOVE", BigDecimal.TEN,
                        null, null, null, null, null)))
                .isInstanceOf(BusinessException.class).hasMessage("股票代码格式无效");
        org.mockito.Mockito.verifyNoInteractions(alertRuleService);
    }

    @Mock
    private AlertRuleService alertRuleService;

    @Test
    void create_normalizesInputAndAppliesDefaults() {
        AlertRuleManagementService service = new AlertRuleManagementService(alertRuleService);

        AlertRuleEntity created = service.create(42L, new AlertRuleCommand(
                " SH600519 ",
                " ",
                null,
                " cross_up ",
                new BigDecimal("1800"),
                null,
                null,
                null,
                "突破提醒",
                null
        ));

        assertThat(created.getUserId()).isEqualTo(42L);
        assertThat(created.getStockCode()).isEqualTo("sh600519");
        assertThat(created.getStockName()).isEqualTo("sh600519");
        assertThat(created.getRuleType()).isEqualTo(AlertMonitorService.RULE_TYPE_PRICE);
        assertThat(created.getConditionType()).isEqualTo(AlertMonitorService.CONDITION_CROSS_UP);
        assertThat(created.getEnabled()).isTrue();
        assertThat(created.getTriggered()).isFalse();
        assertThat(created.getRepeatable()).isFalse();
        assertThat(created.getCooldownMinutes()).isEqualTo(AlertRuleEntity.DEFAULT_COOLDOWN_MINUTES);

        ArgumentCaptor<AlertRuleEntity> captor = ArgumentCaptor.forClass(AlertRuleEntity.class);
        verify(alertRuleService).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(created);
    }

    @Test
    void create_rejectsPriceConditionForTechnicalRule() {
        AlertRuleManagementService service = new AlertRuleManagementService(alertRuleService);

        assertThatThrownBy(() -> service.create(42L, new AlertRuleCommand(
                "sh600519",
                "贵州茅台",
                AlertMonitorService.RULE_TYPE_TECHNICAL,
                AlertMonitorService.CONDITION_ABOVE,
                new BigDecimal("1800"),
                true,
                false,
                30,
                null,
                null
        )))
                .isInstanceOf(BusinessException.class)
                .hasMessage("技术指标预警不支持价格触发条件");
    }
}
