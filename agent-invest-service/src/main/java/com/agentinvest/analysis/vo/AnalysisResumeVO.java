package com.agentinvest.analysis.vo;

import java.util.List;
import java.util.Map;

/** A fresh stream credential, or an authoritative persisted terminal result. */
public record AnalysisResumeVO(
        String sessionId, String status, String ticket, String userQuery, String analysisMode,
        List<String> targetRoles, Map<String, Object> outputs) {
}
