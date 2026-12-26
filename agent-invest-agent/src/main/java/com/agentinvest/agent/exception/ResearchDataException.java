package com.agentinvest.agent.exception;

/**
 * 研报数据异常
 * 当研报数据获取或处理失败时抛出
 */
public class ResearchDataException extends AgentException {

    private static final String ERROR_CODE = "AGENT_RESEARCH_001";

    public ResearchDataException(String stockCode, String message) {
        super(ERROR_CODE,
              String.format("Research data error: stockCode=%s, message=%s", stockCode, message));
    }

    public ResearchDataException(String stockCode, String message, Throwable cause) {
        super(ERROR_CODE,
              String.format("Research data error: stockCode=%s, message=%s", stockCode, message),
              cause);
    }
}
