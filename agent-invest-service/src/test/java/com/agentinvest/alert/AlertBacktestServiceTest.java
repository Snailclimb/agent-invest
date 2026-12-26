package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.market.MarketDataService;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.TechnicalIndicators;
import com.stock.crawler.service.TechnicalIndicatorService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlertBacktestServiceTest {

    @Mock
    private MarketDataService marketDataService;

    @Mock
    private TechnicalIndicatorService technicalIndicatorService;

    @Test
    void priceBacktest_usesWarmupBarsToDetectCrossOnFirstRequestedDay() {
        AlertRuleEntity rule = rule(
                AlertMonitorService.RULE_TYPE_PRICE,
                AlertMonitorService.CONDITION_CROSS_UP,
                new BigDecimal("100")
        );
        List<KLineData> klines = klines(35, index -> index < 5 ? "90" : "110");
        when(marketDataService.getKLineData("sh600519", "day", 35)).thenReturn(klines);

        AlertBacktestService.BacktestResult result = service().backtest(rule, 30);

        assertThat(result.supported()).isTrue();
        assertThat(result.message()).contains("日 K 线").contains("相邻交易日收盘价");
        assertThat(result.sampleCount()).isEqualTo(30);
        assertThat(result.triggerCount()).isEqualTo(1);
        assertThat(result.triggers()).first().satisfies(trigger ->
                assertThat(trigger.date()).isEqualTo(klines.get(5).getDate().toString()));
    }

    @Test
    void technicalBacktest_usesIndicatorWarmupWithoutReducingRequestedSampleCount() {
        AlertRuleEntity rule = rule(
                AlertMonitorService.RULE_TYPE_TECHNICAL,
                AlertMonitorService.CONDITION_RSI_OVERBOUGHT,
                new BigDecimal("70")
        );
        List<KLineData> klines = klines(90, index -> "100");
        when(marketDataService.getKLineData("sh600519", "day", 90)).thenReturn(klines);
        TechnicalIndicators indicators = mock(TechnicalIndicators.class);
        when(indicators.getRsi6()).thenReturn(new BigDecimal("80"));
        when(technicalIndicatorService.calculate(anyList())).thenReturn(indicators);

        AlertBacktestService.BacktestResult result = service().backtest(rule, 30);

        assertThat(result.supported()).isTrue();
        assertThat(result.sampleCount()).isEqualTo(30);
        assertThat(result.triggerCount()).isEqualTo(30);
    }

    @Test
    void priceBacktest_nonCrossConditionDoesNotClaimCrossSemantics() {
        AlertRuleEntity rule = rule(
                AlertMonitorService.RULE_TYPE_PRICE,
                AlertMonitorService.CONDITION_ABOVE,
                new BigDecimal("100")
        );
        List<KLineData> klines = klines(35, index -> "110");
        when(marketDataService.getKLineData("sh600519", "day", 35)).thenReturn(klines);

        AlertBacktestService.BacktestResult result = service().backtest(rule, 30);

        assertThat(result.supported()).isTrue();
        assertThat(result.message()).contains("日 K 线").doesNotContain("交叉");
    }

    private AlertBacktestService service() {
        return new AlertBacktestService(marketDataService, technicalIndicatorService);
    }

    private AlertRuleEntity rule(String ruleType, String conditionType, BigDecimal targetValue) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setStockCode("sh600519");
        rule.setRuleType(ruleType);
        rule.setConditionType(conditionType);
        rule.setTargetValue(targetValue);
        return rule;
    }

    private List<KLineData> klines(int size, java.util.function.IntFunction<String> closeByIndex) {
        List<KLineData> result = new ArrayList<>();
        LocalDate start = LocalDate.of(2025, 1, 1);
        for (int i = 0; i < size; i++) {
            KLineData kline = new KLineData();
            kline.setDate(start.plusDays(i));
            kline.setClose(new BigDecimal(closeByIndex.apply(i)));
            result.add(kline);
        }
        return result;
    }
}
