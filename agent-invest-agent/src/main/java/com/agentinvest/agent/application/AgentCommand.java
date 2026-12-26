package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.agent.BaseAgent;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Agent执行命令
 * 
 * 应用设计模式：命令模式
 * 
 * 优势：
 * 1. 封装Agent执行请求为对象
 * 2. 支持撤销、重试、排队等操作
 * 3. 解耦命令发起者与执行者
 * 
 * 使用示例：
 * <pre>
 * AgentCommand command = new AgentCommand(agent, context, messageConsumer);
 * 
 * // 执行命令
 * AgentOutput output = command.call();
 * 
 * // 取消命令
 * command.cancel();
 * 
 * // 重试命令
 * command.retry();
 * </pre>
 */
@Slf4j
@Getter
public class AgentCommand implements Callable<AgentOutput> {

    private final BaseAgent agent;
    private final AnalysisContext context;
    private final Consumer<AgentMessage> messageConsumer;

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean executed = new AtomicBoolean(false);
    private volatile AgentOutput result;
    private volatile Throwable error;

    public AgentCommand(BaseAgent agent, AnalysisContext context, Consumer<AgentMessage> messageConsumer) {
        this.agent = agent;
        this.context = context;
        this.messageConsumer = messageConsumer;
    }

    @Override
    public AgentOutput call() {
        return execute(messageConsumer);
    }

    private AgentOutput execute(Consumer<AgentMessage> consumer) {
        if (cancelled.get()) {
            log.warn("agent_command_cancelled role={}", agent.getRole().getCode());
            return buildCancelledOutput();
        }

        if (executed.getAndSet(true)) {
            log.warn("agent_command_already_executed role={}", agent.getRole().getCode());
            return result;
        }

        log.debug("agent_command_execute_start role={} sessionId={}", 
                agent.getRole().getCode(), context.getSessionId());

        try {
            result = agent.analyze(context, consumer);
            log.debug("agent_command_execute_complete role={} status={}", 
                    agent.getRole().getCode(), 
                    result != null ? result.getStatus() : "null");
            return result;
        } catch (Exception ex) {
            error = ex;
            log.error("agent_command_execute_failed role={} message={}", 
                    agent.getRole().getCode(), ex.getMessage(), ex);
            throw ex;
        }
    }

    /**
     * 取消命令
     */
    public void cancel() {
        if (executed.get()) {
            log.warn("agent_command_cancel_failed_already_executed role={}", agent.getRole().getCode());
            return;
        }
        cancelled.set(true);
        log.info("agent_command_cancelled role={}", agent.getRole().getCode());
    }

    /**
     * 重试命令
     */
    public AgentOutput retry() {
        return retry(null);
    }

    /**
     * 重试命令（使用新的消息消费者）
     */
    public AgentOutput retry(Consumer<AgentMessage> newMessageConsumer) {
        if (!executed.get()) {
            log.warn("agent_command_retry_failed_not_executed role={}", agent.getRole().getCode());
            return null;
        }

        // 重置状态
        executed.set(false);
        cancelled.set(false);
        result = null;
        error = null;

        Consumer<AgentMessage> consumer = newMessageConsumer != null ? newMessageConsumer : messageConsumer;
        
        log.info("agent_command_retry role={}", agent.getRole().getCode());
        return execute(consumer);
    }

    /**
     * 检查是否已取消
     */
    public boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * 检查是否已执行
     */
    public boolean isExecuted() {
        return executed.get();
    }

    /**
     * 构建取消输出
     */
    private AgentOutput buildCancelledOutput() {
        return AgentOutput.builder()
                .role(agent.getRole())
                .status(AgentOutput.AgentStatus.FAILED)
                .errorMessage("Command was cancelled")
                .build();
    }

    /**
     * 创建命令构建器
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * 命令构建器
     */
    public static class Builder {
        private BaseAgent agent;
        private AnalysisContext context;
        private Consumer<AgentMessage> messageConsumer;

        public Builder agent(BaseAgent agent) {
            this.agent = agent;
            return this;
        }

        public Builder context(AnalysisContext context) {
            this.context = context;
            return this;
        }

        public Builder messageConsumer(Consumer<AgentMessage> messageConsumer) {
            this.messageConsumer = messageConsumer;
            return this;
        }

        public AgentCommand build() {
            if (agent == null || context == null) {
                throw new IllegalArgumentException("Agent and context are required");
            }
            return new AgentCommand(agent, context, messageConsumer);
        }
    }
}
