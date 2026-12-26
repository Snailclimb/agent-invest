package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.AgentRole;
import io.agentscope.core.model.Model;

import java.util.List;
import java.util.function.Supplier;

/**
 * LLM 提供者端口（ACL）。
 * 核心层通过该接口访问模型能力，隔离具体框架与供应商实现。
 */
public interface LlmProviderPort {

    /**
     * 无可用 LLM 时返回给前端/用户的统一说明。
     */
    String LLM_SETUP_USER_HINT =
            "未配置可用的 AI 模型。请打开「全局设置 → 模型配置」，添加供应商并填写 API Key 与模型名称；"
                    + "或在服务器环境变量中配置相应提供商的 Key（如 DEEPSEEK_API_KEY、GLM_API_KEY）。";

    /**
     * 一次解析出实际选用的模型与 provider（含智能路由与健康过滤），避免 getModel/getProviderId 不一致。
     * 需要三者时请只调用本方法一次。
     */
    record RoutedInvocation(Model model, String providerId, String modelName, boolean fallbackUsed,
                            java.util.Map<String, Object> generationParameters, String fallbackReason) {
        public RoutedInvocation(Model model, String providerId, String modelName, boolean fallbackUsed,
                                java.util.Map<String, Object> generationParameters) {
            this(model, providerId, modelName, fallbackUsed, generationParameters, fallbackUsed ? "UNKNOWN" : "NONE");
        }
        public RoutedInvocation(Model model, String providerId, String modelName, boolean fallbackUsed) {
            this(model, providerId, modelName, fallbackUsed, java.util.Map.of());
        }
        public RoutedInvocation { generationParameters = java.util.Map.copyOf(generationParameters); }
    }

    default void freezeExecutionModels(com.agentinvest.agent.core.model.AnalysisContext context) {}

    RoutedInvocation resolveRoutedInvocation(Long strategyId, AgentRole role);

    Model getModel(Long strategyId, AgentRole role);

    String getProviderId(Long strategyId, AgentRole role);

    String getModelName(Long strategyId, AgentRole role);

    boolean hasAvailableModel();

    int availableProviderCount();

    /**
     * Returns currently registered providers in deterministic registration order.
     */
    List<String> availableProviderIds();

    record ProviderOption(String providerId, String modelName) {}

    List<ProviderOption> availableProviderOptions();

    String setupUserHint();

    void reloadProviders();

    <T> T executeWithResilience(String providerId, AgentRole role, Supplier<T> supplier);
}
