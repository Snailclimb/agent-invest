package com.agentinvest.agent.exception;

import lombok.Getter;

/**
 * Agent 模块基础异常类
 * 所有领域异常的父类，提供统一的错误码和错误消息规范
 */
@Getter
public abstract class AgentException extends RuntimeException {

    private final String errorCode;

    protected AgentException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    protected AgentException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    /**
     * 获取格式化的错误信息（包含错误码）
     */
    public String getFormattedMessage() {
        return String.format("[%s] %s", errorCode, getMessage());
    }
}
