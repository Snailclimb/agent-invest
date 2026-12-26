package com.agentinvest.common.result;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 响应状态码
 */
@Getter
@AllArgsConstructor
public enum ResultCode {

    SUCCESS(200, "操作成功"),
    CREATED(201, "创建成功"),
    ACCEPTED(202, "请求已接受"),
    NO_CONTENT(204, "无内容"),

    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未授权"),
    FORBIDDEN(403, "禁止访问"),
    NOT_FOUND(404, "资源不存在"),
    METHOD_NOT_ALLOWED(405, "方法不允许"),
    CONFLICT(409, "资源冲突"),
    UNPROCESSABLE_ENTITY(422, "无法处理的实体"),
    TOO_MANY_REQUESTS(429, "请求过于频繁"),

    INTERNAL_ERROR(500, "服务器内部错误"),
    SERVICE_UNAVAILABLE(503, "服务不可用"),
    GATEWAY_TIMEOUT(504, "网关超时"),

    // 业务错误码 1xxx
    USER_NOT_FOUND(1001, "用户不存在"),
    USER_ALREADY_EXISTS(1002, "用户已存在"),
    PASSWORD_ERROR(1003, "密码错误"),
    TOKEN_EXPIRED(1004, "Token已过期"),
    TOKEN_INVALID(1005, "Token无效"),

    // 股票相关 2xxx
    STOCK_NOT_FOUND(2001, "股票不存在"),
    STOCK_DATA_ERROR(2002, "股票数据获取失败"),
    MARKET_CLOSED(2003, "市场已关闭"),

    // 分析相关 3xxx
    ANALYSIS_NOT_FOUND(3001, "分析记录不存在"),
    ANALYSIS_IN_PROGRESS(3002, "分析正在进行中"),
    ANALYSIS_FAILED(3003, "分析失败"),
    STRATEGY_NOT_FOUND(3004, "策略不存在"),
    AGENT_ERROR(3005, "Agent执行错误"),
    ANALYSIS_REPLAY_EXPIRED(3006, "分析事件已超出保留范围"),

    // LLM相关 4xxx
    LLM_PROVIDER_NOT_FOUND(4001, "LLM提供商不存在"),
    LLM_API_ERROR(4002, "LLM API调用失败"),
    LLM_RATE_LIMIT(4003, "LLM请求频率超限"),
    LLM_TIMEOUT(4004, "LLM请求超时"),
    LLM_NOT_CONFIGURED(4005, "未配置可用的 AI 模型"),
    LLM_PROVIDER_UNAVAILABLE(4006, "所有 LLM 提供商当前均不可用"),

    // 出站安全相关 45xx
    OUTBOUND_URL_FORBIDDEN(4501, "出站 URL 被安全策略阻断"),

    // MCP 相关 5xxx
    MCP_SERVER_NOT_FOUND(5001, "MCP 服务不存在"),
    MCP_SERVER_NAME_DUPLICATE(5002, "MCP 服务名称重复"),
    MCP_SERVER_CONNECT_FAILED(5003, "MCP 服务连接失败"),
    MCP_SERVER_DISABLED(5004, "MCP 服务已禁用"),
    MCP_TRANSPORT_FORBIDDEN(5005, "当前 MCP 传输方式被禁用");

    private final int code;
    private final String message;
}
