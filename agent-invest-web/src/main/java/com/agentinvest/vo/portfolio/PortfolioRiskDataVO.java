package com.agentinvest.vo.portfolio;

import java.time.Instant;
import java.time.LocalDate;

/** 逐票历史风险数据状态；source 表示所用数据的来源，不表示失败来源。 */
public record PortfolioRiskDataVO(
        String stockCode, String stockName, String status, LocalDate asOf,
        Instant fetchedAt, String source, String cacheTier, String reason, Instant retryAt) {
}
