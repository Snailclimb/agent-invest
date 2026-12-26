package com.agentinvest.portfolio.bo;

import com.agentinvest.market.kline.KLineQueryResult;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PortfolioRiskDataBOTest {
    @Test void reasonMappingWhitelistsWithoutExposingExceptions() {
        for (var entry : Map.of("busy","BUSY","timeout","TIMEOUT","empty","NO_DATA",
                "incompatible_basis","INCOMPATIBLE_BASIS","error","FETCH_FAILED",
                "interrupted","INTERRUPTED","upstream-secret-url","UNKNOWN").entrySet()) {
            var row = PortfolioRiskDataBO.from("sh600519","样本",
                    KLineQueryResult.empty(entry.getKey()),false);
            assertThat(row.reason()).isEqualTo(entry.getValue());
            assertThat(row.status()).isEqualTo("UNAVAILABLE");
            assertThat(row.asOf()).isNull();
        }
        assertThat(PortfolioRiskDataBO.from("x","x",KLineQueryResult.empty("unavailable")
                .withFailureDetails("coordination_unavailable",null),false).reason()).isEqualTo("COORDINATION_UNAVAILABLE");
        assertThat(PortfolioRiskDataBO.from("x","x",KLineQueryResult.empty("rate_limited")
                .withFailureDetails("upstream_cooldown",null),false).reason()).isEqualTo("UPSTREAM_COOLDOWN");
    }
}
