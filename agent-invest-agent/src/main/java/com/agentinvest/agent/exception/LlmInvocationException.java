package com.agentinvest.agent.exception;

/**
 * LLM 调用异常
 * 当 LLM 提供者调用失败时抛出
 */
public class LlmInvocationException extends AgentException {

    private static final String ERROR_CODE = "AGENT_LLM_001";

    public LlmInvocationException(String providerId, String message) {
        super(ERROR_CODE,
              String.format("LLM invocation failed: provider=%s, message=%s", providerId, message));
    }

    public LlmInvocationException(String providerId, String message, Throwable cause) {
        super(ERROR_CODE,
              String.format("LLM invocation failed: provider=%s, message=%s", providerId, message),
              cause);
    }

    public LlmInvocationException(String providerId, Throwable cause) {
        super(ERROR_CODE,
              String.format("LLM invocation failed: provider=%s, message=%s", providerId, cause.getMessage()),
              cause);
    }
}
