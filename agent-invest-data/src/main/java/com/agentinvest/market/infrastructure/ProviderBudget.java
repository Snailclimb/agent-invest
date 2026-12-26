package com.agentinvest.market.infrastructure;

import java.time.Duration;
import java.util.Locale;

/** Shared provider identity and admission limits for quotes, K-lines, news and health probes. */
public record ProviderBudget(String provider, Duration refillPeriod, int burst) {
    public static ProviderBudget forSource(String sourceName) {
        String name = sourceName == null ? "" : sourceName.toLowerCase(Locale.ROOT);
        if (name.contains("tencent")) return new ProviderBudget("tencent", Duration.ofMillis(500), 2);
        if (name.contains("eastmoney")) return new ProviderBudget("eastmoney", Duration.ofSeconds(2), 1);
        if (name.contains("sina")) return new ProviderBudget("sina", Duration.ofSeconds(1), 1);
        if (name.contains("baidu")) return new ProviderBudget("baidu", Duration.ofSeconds(5), 1);
        if (name.equals("cls")) return new ProviderBudget("cls", Duration.ofSeconds(5), 1);
        return new ProviderBudget("other", Duration.ofSeconds(5), 1);
    }
}
