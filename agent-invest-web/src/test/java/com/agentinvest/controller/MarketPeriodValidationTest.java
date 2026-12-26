package com.agentinvest.controller;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.common.exception.BusinessException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class MarketPeriodValidationTest {
    @ParameterizedTest @ValueSource(strings = {"hour", "bad", "", "1w"})
    void bothEndpointsRejectUnknownPeriods(String period) {
        var market = mock(MarketDataService.class);
        var controller = new MarketController(market, null, null, null);
        assertThatThrownBy(() -> controller.getKLineData("sh600519", period, 90)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.getKLineResult("sh600519", period, 90)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(market);
    }
    @ParameterizedTest @ValueSource(strings = {"week", "weekly", " W "})
    void aliasesUseOneCanonicalPeriod(String period) {
        var market = mock(MarketDataService.class);
        var controller = new MarketController(market, null, null, null);
        controller.getKLineData("sh600519", period, 3000);
        verify(market).getKLineData("sh600519", "week", 2600);
    }
}
