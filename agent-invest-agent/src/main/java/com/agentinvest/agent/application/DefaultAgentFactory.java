package com.agentinvest.agent.application;

import com.agentinvest.agent.exception.AgentExecutionException;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.agent.BaseAgent;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Agent工厂默认实现
 * 
 * 应用设计模式：工厂方法模式
 * 
 * 特点：
 * 1. 使用ConcurrentHashMap保证线程安全
 * 2. 支持运行时动态注册
 * 3. 提供Spring Bean自动注册能力
 */
@Slf4j
@Component
public class DefaultAgentFactory implements AgentFactory {

    private final Map<AgentRole, Supplier<BaseAgent>> agentCreators = new ConcurrentHashMap<>();

    @Override
    public BaseAgent getAgent(AgentRole role) {
        Supplier<BaseAgent> creator = agentCreators.get(role);
        if (creator == null) {
            throw new AgentExecutionException(null, role.getCode(), "Agent role not registered: " + role);
        }
        return creator.get();
    }

    @Override
    public void registerAgent(AgentRole role, Supplier<BaseAgent> creator) {
        if (role == null || creator == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Agent角色和创建器不能为空");
        }
        agentCreators.put(role, creator);
        log.info("agent_factory_registered role={}", role.getCode());
    }

    @Override
    public boolean isRegistered(AgentRole role) {
        return agentCreators.containsKey(role);
    }

    @Override
    public Set<AgentRole> getRegisteredRoles() {
        return Set.copyOf(agentCreators.keySet());
    }

    /**
     * 批量注册Agent
     *
     * @param registrations 角色与创建器的映射
     */
    public void registerAll(Map<AgentRole, Supplier<BaseAgent>> registrations) {
        if (registrations != null) {
            registrations.forEach(this::registerAgent);
        }
    }

    /**
     * 注销Agent
     *
     * @param role Agent角色
     * @return 是否成功注销
     */
    public boolean unregister(AgentRole role) {
        Supplier<BaseAgent> removed = agentCreators.remove(role);
        if (removed != null) {
            log.info("agent_factory_unregistered role={}", role.getCode());
            return true;
        }
        return false;
    }
}
