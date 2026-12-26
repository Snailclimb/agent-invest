package com.agentinvest.portfolio.bo;

import com.agentinvest.market.kline.KLineQueryResult;
import java.time.Instant;
import java.time.LocalDate;

/** 单笔持仓实际使用的历史数据质量；不携带上游异常正文。 */
public record PortfolioRiskDataBO(
        String stockCode, String stockName, String status, LocalDate asOf,
        Instant fetchedAt, String source, String cacheTier, String reason, Instant retryAt) {

    public static PortfolioRiskDataBO unavailable(String code, String name, String reason) {
        return new PortfolioRiskDataBO(code, name, "UNAVAILABLE", null, null, null, null, reason, null);
    }

    public static PortfolioRiskDataBO from(String code, String name, KLineQueryResult result, boolean usable) {
        if (result == null) return unavailable(code, name, "UNKNOWN");
        String status = !usable ? "UNAVAILABLE" : result.stale() ? "STALE" : "FRESH";
        String outcome = result.stale() ? result.fallbackReason() : result.outcome();
        String reason = "FRESH".equals(status) ? null : reason(outcome, result.failureReason());
        return new PortfolioRiskDataBO(code, name, status,
                usable ? result.asOf() : null, usable ? result.fetchedAt() : null,
                usable ? result.source() : null, usable ? result.cacheTier() : null,
                reason, "FRESH".equals(status) ? null : result.retryAt());
    }

    private static String reason(String outcome, String detail) {
        if ("coordination_unavailable".equals(detail)) return "COORDINATION_UNAVAILABLE";
        if ("rate_limited".equals(outcome)) {
            return switch (detail == null ? "" : detail) {
                case "local_rate_limit" -> "LOCAL_RATE_LIMIT";
                case "upstream_cooldown" -> "UPSTREAM_COOLDOWN";
                default -> "UNKNOWN";
            };
        }
        return switch (outcome == null ? "" : outcome) {
            case "busy" -> "BUSY";
            case "timeout" -> "TIMEOUT";
            case "empty" -> "NO_DATA";
            case "incompatible_basis" -> "INCOMPATIBLE_BASIS";
            case "error", "unavailable", "invalid_request" -> "FETCH_FAILED";
            case "interrupted" -> "INTERRUPTED";
            default -> "UNKNOWN";
        };
    }
}
