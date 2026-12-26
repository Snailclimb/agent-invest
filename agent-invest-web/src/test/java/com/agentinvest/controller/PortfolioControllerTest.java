package com.agentinvest.controller;

import com.agentinvest.portfolio.PortfolioService;
import com.agentinvest.portfolio.bo.PortfolioOverviewBO;
import com.agentinvest.portfolio.bo.PortfolioRiskDataBO;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PortfolioControllerTest {
    @Test void responseMapsRiskMetadataWithoutChangingCoverage() {
        var service = mock(PortfolioService.class);
        var fetched = Instant.parse("2026-10-29T07:00:00Z");
        var retry = Instant.parse("2026-10-30T07:00:00Z");
        when(service.getOverview()).thenReturn(PortfolioOverviewBO.builder()
                .riskCoveredHoldingCount(1).riskEligibleHoldingCount(1).riskDataComplete(false)
                .riskStaleStockCodes(List.of("sh600519"))
                .riskLevelReasons(List.of("HIGH_CONCENTRATION"))
                .riskDataDetails(List.of(new PortfolioRiskDataBO("sh600519","贵州茅台","STALE",
                        LocalDate.of(2026,10,29),fetched,"Sina","redis-stale","LOCAL_RATE_LIMIT",retry))).build());
        var result = new PortfolioController(service).getOverview();
        assertThat(result.getCode()).isEqualTo(200);
        var view = result.getData();
        assertThat(view.getRiskCoveredHoldingCount()).isEqualTo(1);
        assertThat(view.getRiskDataComplete()).isFalse();
        assertThat(view.getRiskLevelReasons()).containsExactly("HIGH_CONCENTRATION");
        var row = view.getRiskDataDetails().getFirst();
        assertThat(row.stockCode()).isEqualTo("sh600519");
        assertThat(row.status()).isEqualTo("STALE");
        assertThat(row.asOf()).isEqualTo(LocalDate.of(2026,10,29));
        assertThat(row.fetchedAt()).isEqualTo(fetched);
        assertThat(row.retryAt()).isEqualTo(retry);
        assertThat(row.reason()).isEqualTo("LOCAL_RATE_LIMIT");
        assertThat(row.source()).isEqualTo("Sina");
        assertThat(row.cacheTier()).isEqualTo("redis-stale");
    }
}
