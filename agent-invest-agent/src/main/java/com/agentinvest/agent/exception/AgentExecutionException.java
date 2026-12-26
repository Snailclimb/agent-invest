package com.agentinvest.agent.exception;

import com.agentinvest.agent.core.model.AgentRole;

/**
 * Agent 执行异常
 * 当 Agent 分析执行失败时抛出
 */
public class AgentExecutionException extends AgentException {

    private static final String ERROR_CODE = "AGENT_EXEC_001";

    public AgentExecutionException(AgentRole role, String stockCode, String message) {
        super(ERROR_CODE,
              String.format("Agent execution failed: role=%s, stockCode=%s, message=%s",
                           role != null ? role.getCode() : "unknown", stockCode, message));
    }

    public AgentExecutionException(AgentRole role, String stockCode, Throwable cause) {
        super(ERROR_CODE,
              String.format("Agent execution failed: role=%s, stockCode=%s, message=%s",
                           role != null ? role.getCode() : "unknown", stockCode, cause.getMessage()),
              cause);
    }

    public AgentExecutionException(String message, Throwable cause) {
        super(ERROR_CODE, message, cause);
    }
}
