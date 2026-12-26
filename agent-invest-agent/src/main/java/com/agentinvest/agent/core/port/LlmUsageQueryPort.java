package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.LlmUsageQualitySummary;

import java.time.LocalDateTime;
import java.util.List;

/**
 * LLM 调用质量查询端口。
 */
public interface LlmUsageQueryPort {

    List<LlmUsageQualitySummary> getQualitySummaries(LocalDateTime startTime, LocalDateTime endTime);
}
