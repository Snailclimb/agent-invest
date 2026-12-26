package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.AnalysisContext;

/**
 * 记忆存储端口（ACL）。
 */
public interface MemoryStorePort {

    void enrichContext(AnalysisContext context);

    void persistContext(AnalysisContext context);
}
