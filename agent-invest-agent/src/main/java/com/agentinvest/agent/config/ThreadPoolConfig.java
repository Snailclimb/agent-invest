package com.agentinvest.agent.config;

import com.agentinvest.agent.util.AgentConstants;
import com.agentinvest.common.util.ThreadFactoryUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 线程池配置
 * 为不同业务域配置独立的线程池
 */
@Slf4j
@Configuration
public class ThreadPoolConfig {

    /**
     * 虚拟线程执行器
     * 用于 SSE 流式推送等轻量级任务
     */
    @Bean({"virtualThreadExecutor", "taskExecutor"})
    public ExecutorService virtualThreadExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * Agent 分析任务线程池
     * 用于执行 Agent 分析任务（技术分析、基本面分析、舆情分析等）
     */
    @Bean("agentAnalysisExecutor")
    public ThreadPoolExecutor agentAnalysisExecutor() {
        return new ThreadPoolExecutor(
                AgentConstants.AGENT_POOL_CORE_SIZE,
                AgentConstants.AGENT_POOL_MAX_SIZE,
                AgentConstants.AGENT_POOL_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(AgentConstants.AGENT_POOL_QUEUE_CAPACITY),
                ThreadFactoryUtils.create("agent-analysis"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }

    /**
     * 研报数据抓取线程池
     * 用于执行研报数据抓取任务
     */
    @Bean("researchFetchExecutor")
    public ThreadPoolExecutor researchFetchExecutor() {
        return new ThreadPoolExecutor(
                AgentConstants.RESEARCH_FETCH_POOL_CORE_SIZE,
                AgentConstants.RESEARCH_FETCH_POOL_MAX_SIZE,
                AgentConstants.RESEARCH_FETCH_POOL_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(AgentConstants.RESEARCH_FETCH_POOL_QUEUE_CAPACITY),
                ThreadFactoryUtils.create("research-fetch"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }
}
