package com.agentinvest.agent.util;

/**
 * Agent 模块常量定义
 */
public final class AgentConstants {

    private AgentConstants() {
    }

    // ==================== LLM 调用相关 ====================

    /**
     * LLM 流式调用超时时间（秒）
     */
    public static final int LLM_STREAM_TIMEOUT_SECONDS = 180;

    // ==================== Agent 分析线程池 ====================

    public static final int AGENT_POOL_CORE_SIZE = 4;
    public static final int AGENT_POOL_MAX_SIZE = 8;
    public static final int AGENT_POOL_QUEUE_CAPACITY = 100;
    public static final long AGENT_POOL_KEEP_ALIVE_SECONDS = 60L;

    // ==================== 研报抓取线程池 ====================

    public static final int RESEARCH_FETCH_POOL_CORE_SIZE = 2;
    public static final int RESEARCH_FETCH_POOL_MAX_SIZE = 4;
    public static final int RESEARCH_FETCH_POOL_QUEUE_CAPACITY = 50;
    public static final long RESEARCH_FETCH_POOL_KEEP_ALIVE_SECONDS = 60L;
}
