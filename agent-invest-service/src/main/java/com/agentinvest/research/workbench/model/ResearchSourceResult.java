package com.agentinvest.research.workbench.model;

import java.time.Instant;

/** 工作台单个数据源结果。 */
public record ResearchSourceResult(
    String name,
    ResearchSourceStatus status,
    String source,
    Instant fetchedAt,
    Long elapsedMs,
    Boolean stale,
    ResearchFailureType failureType,
    String message,
    Object data) {}
