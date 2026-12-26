package com.agentinvest.alert;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AlertRuleDraftServiceTest {

    private final AlertRuleDraftService service = new AlertRuleDraftService();

    @Test
    void buildDraft_mapsVolumeSignalAndNormalizesStock() {
        AlertRuleDraftService.AlertRuleDraft draft = service.buildDraft(
                " SH600519 ", "贵州茅台", "观察是否放量突破前高");

        assertThat(draft.stockCode()).isEqualTo("sh600519");
        assertThat(draft.stockName()).isEqualTo("贵州茅台");
        assertThat(draft.ruleType()).isEqualTo(AlertMonitorService.RULE_TYPE_PRICE);
        assertThat(draft.conditionType()).isEqualTo(AlertMonitorService.CONDITION_VOLUME_SURGE);
        assertThat(draft.targetValue()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(draft.confidence()).isEqualTo("MEDIUM");
    }

    @Test
    void buildDraft_mapsRsiOversoldSignal() {
        AlertRuleDraftService.AlertRuleDraft draft = service.buildDraft(
                "sz000001", "平安银行", "RSI 进入超卖低位");

        assertThat(draft.ruleType()).isEqualTo(AlertMonitorService.RULE_TYPE_TECHNICAL);
        assertThat(draft.conditionType()).isEqualTo(AlertMonitorService.CONDITION_RSI_OVERSOLD);
        assertThat(draft.targetValue()).isEqualByComparingTo(new BigDecimal("30"));
        assertThat(draft.confidence()).isEqualTo("HIGH");
    }
}
