package com.agentinvest.agent.core.strategy;

import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AnalysisContext;

import java.util.function.Consumer;

/**
 * 执行策略接口
 * 
 * 应用设计模式：策略模式
 * 
 * 优势：
 * 1. 新增执行模式无需修改编排器
 * 2. 每种策略独立封装，职责单一
 * 3. 支持运行时动态切换策略
 * 
 * 内置策略：
 * - PipelineExecutionStrategy: 标准流水线（研究员→并行分析→风控→投资经理）
 * - DebateExecutionStrategy: 辩论模式（多轮基本面vs风控对抗）
 * - TargetRolesExecutionStrategy: 定向执行指定Agent
 * 
 * 使用示例：
 * <pre>
 * ExecutionStrategy strategy = strategyMap.get("DEBATE");
 * strategy.execute(context, messageConsumer);
 * </pre>
 */
public interface ExecutionStrategy {

    /**
     * 执行分析流程
     *
     * @param context         分析上下文
     * @param messageConsumer 消息消费者（用于SSE推送）
     */
    void execute(AnalysisContext context, Consumer<AgentMessage> messageConsumer);

    /**
     * 获取策略名称
     *
     * @return 策略名称（如 "PIPELINE", "DEBATE", "TARGET_ROLES"）
     */
    String getStrategyName();

    /**
     * 获取策略描述
     *
     * @return 策略描述
     */
    default String getDescription() {
        return "Execution strategy: " + getStrategyName();
    }
}
