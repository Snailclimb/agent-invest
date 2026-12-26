package com.agentinvest.vo.research;

import com.agentinvest.research.workbench.model.ResearchFailureType;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;

import java.time.Instant;

/** 工作台数据源响应。 */
public record ResearchSourceVO(
    String name,
    ResearchSourceStatus status,
    String source,
    Instant fetchedAt,
    Long elapsedMs,
    Boolean stale,
    ResearchFailureType failureType,
    String message) {}
