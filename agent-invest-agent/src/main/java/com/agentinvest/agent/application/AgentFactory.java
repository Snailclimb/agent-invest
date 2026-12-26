package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.agent.BaseAgent;

import java.util.function.Supplier;

/**
 * Agent工厂接口
 * 
 * 应用设计模式：工厂方法模式
 * 
 * 优势：
 * 1. 支持动态注册新Agent类型
 * 2. 解耦Agent创建与使用
 * 3. 遵循开闭原则（新增Agent无需修改编排器）
 * 
 * 使用示例：
 * <pre>
 * // 注册Agent
 * agentFactory.registerAgent(AgentRole.TECHNICAL_ANALYST, TechnicalAnalystAgent::new);
 * 
 * // 获取Agent
 * BaseAgent agent = agentFactory.getAgent(AgentRole.TECHNICAL_ANALYST);
 * </pre>
 */
public interface AgentFactory {

    /**
     * 根据角色获取Agent实例
     *
     * @param role Agent角色
     * @return Agent实例
     * @throws IllegalArgumentException 如果角色未注册
     */
    BaseAgent getAgent(AgentRole role);

    /**
     * 注册Agent创建器
     *
     * @param role    Agent角色
     * @param creator Agent创建器（支持延迟加载和依赖注入）
     */
    void registerAgent(AgentRole role, Supplier<BaseAgent> creator);

    /**
     * 检查角色是否已注册
     *
     * @param role Agent角色
     * @return 是否已注册
     */
    boolean isRegistered(AgentRole role);

    /**
     * 获取所有已注册的角色
     *
     * @return 已注册角色集合
     */
    java.util.Set<AgentRole> getRegisteredRoles();
}
