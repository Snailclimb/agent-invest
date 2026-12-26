package com.agentinvest.agent.exception;

/**
 * 提示词模板异常
 * 当提示词模板加载或渲染失败时抛出
 */
public class PromptTemplateException extends AgentException {

    private static final String ERROR_CODE = "AGENT_PROMPT_001";

    public PromptTemplateException(String templateName, String message) {
        super(ERROR_CODE,
              String.format("Prompt template error: template=%s, message=%s", templateName, message));
    }

    public PromptTemplateException(String templateName, String message, Throwable cause) {
        super(ERROR_CODE,
              String.format("Prompt template error: template=%s, message=%s", templateName, message),
              cause);
    }
}
