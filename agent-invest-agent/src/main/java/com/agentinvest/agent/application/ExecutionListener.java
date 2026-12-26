package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.application.AnalysisSession;

/**
 * 执行状态监听器接口
 * 
 * 应用设计模式：观察者模式
 * 
 * 优势：
 * 1. 解耦状态通知与执行逻辑
 * 2. 支持多个监听器同时订阅
 * 3. 易于扩展新的监听器（如日志、监控、告警）
 * 
 * 使用示例：
 * <pre>
 * // 实现监听器
 * public class LoggingExecutionListener implements ExecutionListener {
 *     @Override
 *     public void onAgentStart(AgentRole role, AnalysisContext context) {
 *         log.info("Agent started: {}", role.getCode());
 *     }
 * }
 * 
 * // 注册监听器
 * eventPublisher.addListener(new LoggingExecutionListener());
 * </pre>
 */
public interface ExecutionListener {

    /**
     * 会话开始
     *
     * @param session 分析会话
     */
    default void onSessionStart(AnalysisSession session) {
        // 默认空实现，子类可覆盖
    }

    /**
     * Agent开始执行
     *
     * @param role    Agent角色
     * @param context 分析上下文
     */
    default void onAgentStart(AgentRole role, AnalysisContext context) {
        // 默认空实现，子类可覆盖
    }

    /**
     * Agent执行完成
     *
     * @param role   Agent角色
     * @param output 执行输出
     */
    default void onAgentComplete(AgentRole role, AgentOutput output) {
        // 默认空实现，子类可覆盖
    }

    /**
     * Agent执行失败
     *
     * @param role  Agent角色
     * @param error 错误信息
     */
    default void onAgentError(AgentRole role, Throwable error) {
        // 默认空实现，子类可覆盖
    }

    /**
     * 会话完成
     *
     * @param session 分析会话
     */
    default void onSessionComplete(AnalysisSession session) {
        // 默认空实现，子类可覆盖
    }

    /**
     * 会话失败
     *
     * @param session 分析会话
     * @param error   错误信息
     */
    default void onSessionError(AnalysisSession session, Throwable error) {
        // 默认空实现，子类可覆盖
    }

    /**
     * 获取监听器名称
     *
     * @return 监听器名称
     */
    default String getName() {
        return this.getClass().getSimpleName();
    }
}
