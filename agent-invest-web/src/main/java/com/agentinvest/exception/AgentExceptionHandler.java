package com.agentinvest.exception;

import com.agentinvest.agent.exception.AgentException;
import com.agentinvest.agent.exception.AgentExecutionException;
import com.agentinvest.agent.exception.LlmInvocationException;
import com.agentinvest.agent.exception.PromptTemplateException;
import com.agentinvest.agent.exception.ResearchDataException;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.regex.Pattern;

/**
 * Agent 模块异常处理器
 * 补全 AgentException 层次的 HTTP 响应映射，与 GlobalExceptionHandler 配合使用
 */
@Slf4j
@RestControllerAdvice
public class AgentExceptionHandler {

    private static final int MAX_ERROR_MESSAGE_LENGTH = 200;
    private static final Pattern CREDENTIAL_PATTERN = Pattern.compile(
            "(?i)(api[_-]?key|apikey|bearer|token|password|secret)[=:\\s]*[\\w\\-\\.+/=]+"
    );
    private static final Pattern SK_KEY_PATTERN = Pattern.compile("sk-[a-zA-Z0-9]{20,}");

    /**
     * LLM 调用失败异常
     * 属于外部服务不可用，返回 503
     */
    @ExceptionHandler(LlmInvocationException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Result<Void> handleLlmInvocationException(LlmInvocationException e) {
        log.error("llm_invocation_exception code={} message={}", e.getErrorCode(), sanitizeMessage(e.getMessage()));
        return Result.error(ResultCode.LLM_API_ERROR);
    }

    /**
     * Agent 执行失败异常
     */
    @ExceptionHandler(AgentExecutionException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleAgentExecutionException(AgentExecutionException e) {
        log.error("agent_execution_exception code={} message={}", e.getErrorCode(), sanitizeMessage(e.getMessage()));
        return Result.error(ResultCode.AGENT_ERROR);
    }

    /**
     * 提示词模板加载或渲染失败异常
     */
    @ExceptionHandler(PromptTemplateException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handlePromptTemplateException(PromptTemplateException e) {
        log.error("prompt_template_exception code={} message={}", e.getErrorCode(), sanitizeMessage(e.getMessage()));
        return Result.error(ResultCode.ANALYSIS_FAILED);
    }

    /**
     * 研报数据获取或处理失败异常
     */
    @ExceptionHandler(ResearchDataException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleResearchDataException(ResearchDataException e) {
        log.error("research_data_exception code={} message={}", e.getErrorCode(), sanitizeMessage(e.getMessage()));
        return Result.error(ResultCode.ANALYSIS_FAILED);
    }

    /**
     * AgentException 基类兜底处理
     * 捕获未被以上具体 handler 覆盖的 AgentException 子类
     */
    @ExceptionHandler(AgentException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleAgentException(AgentException e) {
        log.error("agent_exception code={} message={}", e.getErrorCode(), sanitizeMessage(e.getMessage()));
        return Result.error(ResultCode.AGENT_ERROR);
    }

    /**
     * 脱敏并截断错误消息
     * 移除可能包含的敏感信息（API Key、密码等）
     */
    private String sanitizeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "[no message]";
        }
        String sanitized = CREDENTIAL_PATTERN.matcher(message).replaceAll("$1=***");
        sanitized = SK_KEY_PATTERN.matcher(sanitized).replaceAll("sk-***");
        if (sanitized.length() > MAX_ERROR_MESSAGE_LENGTH) {
            return sanitized.substring(0, MAX_ERROR_MESSAGE_LENGTH) + "...";
        }
        return sanitized;
    }
}
