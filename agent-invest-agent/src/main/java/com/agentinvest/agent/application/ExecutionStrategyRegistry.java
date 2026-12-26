package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.strategy.ExecutionStrategy;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 执行策略注册表
 *
 * 管理所有可用的执行策略，支持根据分析模式动态选择策略。
 * 默认使用 AgentScope 流水线策略（ReActAgent 自主调用工具）。
 */
@Slf4j
@Component
public class ExecutionStrategyRegistry {

    private final Map<String, ExecutionStrategy> strategies = new HashMap<>();
    @Getter
    private final ExecutionStrategy defaultStrategy;

    public ExecutionStrategyRegistry(List<ExecutionStrategy> executionStrategies) {
        List<ExecutionStrategy> safeStrategies = executionStrategies == null ? List.of() : executionStrategies;
        if (executionStrategies != null) {
            executionStrategies.forEach(this::registerStrategy);
        }
        this.defaultStrategy = safeStrategies.stream()
                .filter(strategy -> "AGENTSCOPE_PIPELINE".equalsIgnoreCase(strategy.getStrategyName()))
                .findFirst()
                .orElseGet(() -> safeStrategies.isEmpty() ? null : safeStrategies.getFirst());

        log.info("execution_strategy_registry_initialized strategies={} default={}",
                strategies.keySet(), defaultStrategy != null ? defaultStrategy.getStrategyName() : "none");
    }

    /**
     * 注册策略
     *
     * @param strategy 执行策略
     */
    public void registerStrategy(ExecutionStrategy strategy) {
        strategies.put(strategy.getStrategyName(), strategy);
        log.debug("execution_strategy_registered name={}", strategy.getStrategyName());
    }

    /**
     * 获取策略
     *
     * @param strategyName 策略名称
     * @return 执行策略
     */
    public ExecutionStrategy getStrategy(String strategyName) {
        if (defaultStrategy == null) {
            throw new IllegalStateException("No execution strategy is available");
        }
        if (strategyName == null || strategyName.isBlank()) {
            return defaultStrategy;
        }
        return strategies.getOrDefault(strategyName.toUpperCase(), defaultStrategy);
    }

    /**
     * 根据上下文选择策略
     *
     * @param context 分析上下文
     * @return 执行策略
     */
    public ExecutionStrategy selectStrategy(AnalysisContext context) {
        // 根据分析模式选择，未指定时使用默认策略
        String analysisMode = context.getAnalysisMode();
        return getStrategy(analysisMode);
    }

    /**
     * 获取所有策略名称
     */
    public java.util.Set<String> getStrategyNames() {
        return strategies.keySet();
    }

}
