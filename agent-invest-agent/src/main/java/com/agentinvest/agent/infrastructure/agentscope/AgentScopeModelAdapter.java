package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.infrastructure.llm.LLMProviderManager;
import com.agentinvest.agent.core.model.AgentRole;
import io.agentscope.core.model.Model;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * AgentScope Model 适配器
 *
 * 将 LLMProviderManager 的 AgentScope OpenAIChatModel 暴露给 ReActAgent。
 * 迁移后无需 ResilienceModelWrapper 中转，直接使用原生 AgentScope 模型，
 * 保证多轮对话（含 TOOL 角色消息）完整传递给 LLM。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentScopeModelAdapter {

    private final LLMProviderManager llmProviderManager;

    /**
     * 获取 AgentScope Model
     *
     * @param strategyId 策略 ID（可选，用于策略级 LLM 配置）
     * @param role       Agent 角色（用于确定 LLM 提供者）
     * @return AgentScope Model 实例
     */
    public Model createModel(Long strategyId, AgentRole role) {
        return createRoutedModel(strategyId, role).model();
    }

    /**
     * 获取 AgentScope Model 及其实际路由元数据。
     *
     * ReActAgent 会直接持有返回的 Model 执行多轮工具调用，调用结束后的 usage 日志
     * 必须复用同一次路由得到的 provider/model，避免健康状态变化导致日志记到另一个供应商。
     */
    public RoutedInvocation createRoutedModel(Long strategyId, AgentRole role) {
        RoutedInvocation inv = llmProviderManager.resolveRoutedInvocation(strategyId, role);

        log.debug("agentscope_model_resolved strategyId={} role={} providerId={} model={}",
                strategyId, role != null ? role.getCode() : "null", inv.providerId(), inv.modelName());

        return inv;
    }

    public RoutedInvocation createRoutedModel(com.agentinvest.agent.core.model.AnalysisContext context, AgentRole role) {
        return context.pinModel(role.getCode(), () -> createRoutedModel(context.getStrategyId(), role));
    }

    /**
     * 创建默认 AgentScope Model（使用系统默认配置）
     */
    public Model createDefaultModel() {
        return createModel(null, null);
    }

    /**
     * 检查是否有可用的模型
     */
    public boolean hasAvailableModel() {
        return llmProviderManager.hasAvailableModel();
    }

    /**
     * 获取所有可用的提供者
     */
    public Set<String> getAvailableProviders() {
        return llmProviderManager.getAvailableProviders();
    }
}
