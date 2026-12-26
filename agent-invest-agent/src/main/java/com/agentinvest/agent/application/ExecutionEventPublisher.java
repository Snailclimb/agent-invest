package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.application.AnalysisSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 执行事件发布器
 * 
 * 应用设计模式：观察者模式
 * 
 * 特点：
 * 1. 使用CopyOnWriteArrayList保证线程安全
 * 2. 支持多个监听器同时订阅
 * 3. 监听器异常不影响其他监听器
 */
@Slf4j
@Component
public class ExecutionEventPublisher {

    private final List<ExecutionListener> listeners = new CopyOnWriteArrayList<>();

    @org.springframework.beans.factory.annotation.Autowired
    void registerListeners(List<ExecutionListener> beans) {
        beans.forEach(this::addListener);
    }

    /**
     * 添加监听器
     *
     * @param listener 监听器
     */
    public void addListener(ExecutionListener listener) {
        listeners.add(listener);
        log.debug("execution_listener_added name={}", listener.getName());
    }

    /**
     * 移除监听器
     *
     * @param listener 监听器
     */
    public void removeListener(ExecutionListener listener) {
        listeners.remove(listener);
        log.debug("execution_listener_removed name={}", listener.getName());
    }

    /**
     * 发布会话开始事件
     */
    public void publishSessionStart(AnalysisSession session) {
        for (ExecutionListener listener : listeners) {
            try {
                listener.onSessionStart(session);
            } catch (Exception ex) {
                log.warn("listener_session_start_failed listener={} message={}", 
                        listener.getName(), ex.getMessage());
            }
        }
    }

    /**
     * 发布Agent开始事件
     */
    public void publishAgentStart(AgentRole role, AnalysisContext context) {
        for (ExecutionListener listener : listeners) {
            try {
                listener.onAgentStart(role, context);
            } catch (Exception ex) {
                log.warn("listener_agent_start_failed listener={} role={} message={}", 
                        listener.getName(), role.getCode(), ex.getMessage());
            }
        }
    }

    /**
     * 发布Agent完成事件
     */
    public void publishAgentComplete(AgentRole role, AgentOutput output) {
        for (ExecutionListener listener : listeners) {
            try {
                listener.onAgentComplete(role, output);
            } catch (Exception ex) {
                log.warn("listener_agent_complete_failed listener={} role={} message={}", 
                        listener.getName(), role.getCode(), ex.getMessage());
            }
        }
    }

    /**
     * 发布Agent错误事件
     */
    public void publishAgentError(AgentRole role, Throwable error) {
        for (ExecutionListener listener : listeners) {
            try {
                listener.onAgentError(role, error);
            } catch (Exception ex) {
                log.warn("listener_agent_error_failed listener={} role={} message={}", 
                        listener.getName(), role.getCode(), ex.getMessage());
            }
        }
    }

    /**
     * 发布会话完成事件
     */
    public void publishSessionComplete(AnalysisSession session) {
        for (ExecutionListener listener : listeners) {
            try {
                listener.onSessionComplete(session);
            } catch (Exception ex) {
                log.warn("listener_session_complete_failed listener={} message={}", 
                        listener.getName(), ex.getMessage());
            }
        }
    }

    /**
     * 发布会话错误事件
     */
    public void publishSessionError(AnalysisSession session, Throwable error) {
        for (ExecutionListener listener : listeners) {
            try {
                listener.onSessionError(session, error);
            } catch (Exception ex) {
                log.warn("listener_session_error_failed listener={} message={}", 
                        listener.getName(), ex.getMessage());
            }
        }
    }

    /**
     * 获取监听器数量
     */
    public int getListenerCount() {
        return listeners.size();
    }
}
