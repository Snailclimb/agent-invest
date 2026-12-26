package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.port.LlmProviderPort;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.infrastructure.persistence.mapper.LlmProviderConfigQueryMapper;
import com.agentinvest.agent.infrastructure.persistence.mapper.LlmProviderConfigQueryMapper.ProviderConfigRow;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.security.OutboundUrlValidator;
import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.security.OutboundHttpClientFactory;
import io.agentscope.core.formatter.Formatter;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.agentscope.extensions.model.openai.compat.deepseek.DeepSeekFormatter;
import io.agentscope.extensions.model.openai.compat.glm.GLMFormatter;
import io.agentscope.extensions.model.openai.compat.kimi.KimiFormatter;
import io.agentscope.extensions.model.openai.compat.minimax.MiniMaxFormatter;
import io.agentscope.extensions.model.openai.dto.OpenAIMessage;
import io.agentscope.extensions.model.openai.dto.OpenAIRequest;
import io.agentscope.extensions.model.openai.dto.OpenAIResponse;
import io.agentscope.extensions.model.openai.formatter.OpenAIChatFormatter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * LLM 提供者管理器
 * 管理多个 AgentScope OpenAIChatModel 实例，提供 Resilience4j 弹性保护
 */
@Slf4j
@Component
public class LLMProviderManager implements LlmProviderPort {

    /**
     * 无可用 LLM 时返回给前端/用户的统一说明（与 {@link ResultCode#LLM_NOT_CONFIGURED} 配套使用）
     */
    public static final String LLM_SETUP_USER_HINT = LlmProviderPort.LLM_SETUP_USER_HINT;

    private final StrategyLlmRoutingService strategyLlmRoutingService;
    private final LlmProviderConfigQueryMapper llmProviderConfigQueryMapper;
    private final LlmResilienceDecorator resilienceDecorator;
    private final LLMSmartRoutingService smartRoutingService;
    private final SensitiveDataEncryptor sensitiveDataEncryptor;
    private final OutboundUrlValidator outboundUrlValidator;
    private final OutboundHttpClientFactory outboundHttpClientFactory;

    @Value("${app.llm.default-provider:deepseek}")
    private String defaultProvider;

    @Value("${app.llm.deepseek.api-key:}")
    private String deepseekApiKey;

    @Value("${app.llm.deepseek.base-url:https://api.deepseek.com}")
    private String deepseekBaseUrl;

    @Value("${app.llm.deepseek.model:deepseek-v4-flash}")
    private String deepseekModel;

    @Value("${app.llm.deepseek.max-tokens:4096}")
    private Integer deepseekMaxTokens;

    @Value("${app.llm.openai.api-key:}")
    private String openaiApiKey;

    @Value("${app.llm.openai.base-url:https://api.openai.com}")
    private String openaiBaseUrl;

    @Value("${app.llm.openai.model:gpt-5.4-mini}")
    private String openaiModel;

    @Value("${app.llm.openai.max-tokens:4096}")
    private Integer openaiMaxTokens;

    @Value("${app.llm.glm.api-key:}")
    private String glmApiKey;

    @Value("${app.llm.glm.base-url:https://open.bigmodel.cn/api/paas/v4}")
    private String glmBaseUrl;

    @Value("${app.llm.glm.model:glm-5.1}")
    private String glmModel;

    @Value("${app.llm.glm.max-tokens:4096}")
    private Integer glmMaxTokens;

    private final Map<String, OpenAIChatModel> models = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> generationParameters = new ConcurrentHashMap<>();
    private final Map<String, String> modelNames = new ConcurrentHashMap<>();
    private final List<String> providerOrder = new CopyOnWriteArrayList<>();

    public LLMProviderManager(
            StrategyLlmRoutingService strategyLlmRoutingService,
            LlmProviderConfigQueryMapper llmProviderConfigQueryMapper,
            LlmResilienceDecorator resilienceDecorator,
            LLMSmartRoutingService smartRoutingService,
            SensitiveDataEncryptor sensitiveDataEncryptor,
            OutboundUrlValidator outboundUrlValidator,
            OutboundHttpClientFactory outboundHttpClientFactory
    ) {
        this.strategyLlmRoutingService = strategyLlmRoutingService;
        this.llmProviderConfigQueryMapper = llmProviderConfigQueryMapper;
        this.resilienceDecorator = resilienceDecorator;
        this.smartRoutingService = smartRoutingService;
        this.sensitiveDataEncryptor = sensitiveDataEncryptor;
        this.outboundUrlValidator = outboundUrlValidator;
        this.outboundHttpClientFactory = outboundHttpClientFactory;
    }

    @PostConstruct
    public void init() {
        reloadProviders();
    }

    /**
     * 从数据库重载 provider 配置（热更新）
     */
    public synchronized void reloadProvidersFromDatabase() {
        reloadProviders();
    }

    @Override
    public synchronized void reloadProviders() {
        models.clear();
        modelNames.clear();
        generationParameters.clear();
        providerOrder.clear();

        List<ProviderConfigBO> providerConfigs = loadActiveProviderConfigs();
        if (!providerConfigs.isEmpty()) {
            int registeredCount = 0;
            for (ProviderConfigBO config : providerConfigs) {
                if (registerModel(
                        config.providerId(),
                        config.baseUrl(),
                        config.apiKey(),
                        config.modelName(),
                        config.temperature(),
                        config.maxTokens())) {
                    registeredCount++;
                }
            }
            if (registeredCount > 0) {
                modelNames.put("default", getDefaultModelName());
                log.info("llm_providers_reloaded source=database count={} registered={}",
                        providerConfigs.size(), registeredCount);
                return;
            }
            log.warn("llm_provider_fallback_to_properties reason=database_providers_register_failed count={}",
                    providerConfigs.size());
        }

        // 兼容兜底：数据库没有有效配置时，使用配置文件
        int fallbackCount = loadFromApplicationProperties();
        modelNames.put("default", getDefaultModelName());
        if (providerConfigs.isEmpty()) {
            log.warn("llm_provider_fallback_to_properties reason=no_active_database_provider registered={}",
                    fallbackCount);
        }
    }

    private List<ProviderConfigBO> loadActiveProviderConfigs() {
        try {
            return llmProviderConfigQueryMapper.selectActiveProviders()
                    .stream()
                    .map(this::toProviderConfig)
                    .filter(Objects::nonNull)
                    .toList();
        } catch (RuntimeException ex) {
            log.warn("llm_provider_load_failed source=mybatis message={}", ex.getMessage(), ex);
            return List.of();
        }
    }

    private ProviderConfigBO toProviderConfig(ProviderConfigRow row) {
        try {
            return new ProviderConfigBO(
                    row.providerId(),
                    row.modelName(),
                    sensitiveDataEncryptor.decrypt(row.apiKey()),
                    row.baseUrl(),
                    row.temperature() == null ? 0.7D : row.temperature(),
                    row.maxTokens() == null ? 4096 : row.maxTokens()
            );
        } catch (RuntimeException ex) {
            log.warn("llm_provider_decrypt_failed provider={} message={}", row.providerId(), ex.getMessage());
            return null;
        }
    }

    private int loadFromApplicationProperties() {
        int registeredCount = 0;
        if (deepseekApiKey != null && !deepseekApiKey.isEmpty()) {
            if (registerModel(
                    "deepseek",
                    deepseekBaseUrl,
                    deepseekApiKey,
                    deepseekModel,
                    0.7D,
                    deepseekMaxTokens)) {
                registeredCount++;
                log.info("llm_model_registered provider=deepseek model={}", deepseekModel);
            }
        }
        if (openaiApiKey != null && !openaiApiKey.isEmpty()) {
            if (registerModel(
                    "openai",
                    openaiBaseUrl,
                    openaiApiKey,
                    openaiModel,
                    0.7D,
                    openaiMaxTokens)) {
                registeredCount++;
                log.info("llm_model_registered provider=openai model={}", openaiModel);
            }
        }
        if (glmApiKey != null && !glmApiKey.isEmpty()) {
            if (registerModel(
                    "glm",
                    glmBaseUrl,
                    glmApiKey,
                    glmModel,
                    0.7D,
                    glmMaxTokens)) {
                registeredCount++;
                log.info("llm_model_registered provider=glm model={}", glmModel);
            }
        }
        return registeredCount;
    }

    /**
     * 注册模型（使用 AgentScope OpenAIChatModel）
     */
    private boolean registerModel(
            String providerId,
            String baseUrl,
            String apiKey,
            String model,
            Double temperature,
            Integer maxTokens) {
        try {
            if (providerId == null || providerId.isBlank()
                    || baseUrl == null || baseUrl.isBlank()
                    || apiKey == null || apiKey.isBlank()
                    || model == null || model.isBlank()) {
                return false;
            }
            outboundUrlValidator.validateHttpUrl(baseUrl, "LLM provider " + providerId + " baseUrl");
            GenerateOptions defaultOptions = buildGenerateOptions(model, temperature, maxTokens);

            OpenAIChatModel chatModel = OpenAIChatModel.builder()
                    .apiKey(apiKey)
                    .modelName(model)
                    .baseUrl(baseUrl)
                    .formatter(resolveProviderFormatter(providerId))
                    .generateOptions(defaultOptions)
                    .httpTransport(new AgentScopeHttpTransport(outboundHttpClientFactory, outboundUrlValidator))
                    .stream(true)
                    .build();

            models.put(providerId, chatModel);
            modelNames.put(providerId, model);
            smartRoutingService.registerModel(providerId, model);
            generationParameters.put(providerId, Map.of("temperature", defaultOptions.getTemperature(),
                    "maxTokens", defaultOptions.getMaxTokens()));
            providerOrder.remove(providerId);
            providerOrder.add(providerId);
            return true;
        } catch (RuntimeException ex) {
            log.error("llm_model_register_failed provider={} model={} message={}",
                    providerId, model, ex.getMessage(), ex);
            return false;
        }
    }

    static GenerateOptions buildGenerateOptions(
            String model,
            Double temperature,
            Integer maxTokens) {
        double normalizedTemperature = temperature == null ? 0.7D : temperature;
        int normalizedMaxTokens = maxTokens == null || maxTokens <= 0 ? 4096 : maxTokens;
        return GenerateOptions.builder()
                .modelName(model)
                .temperature(normalizedTemperature)
                .maxTokens(normalizedMaxTokens)
                .build();
    }

    /**
     * 为 AgentScope 的 OpenAI 兼容模型选择供应商格式化器。
     *
     * <p>2.0.1 将 DeepSeek、GLM、Kimi/Moonshot、MiniMax 的协议差异收敛到专用
     * formatter；未知的 OpenAI 兼容 provider 继续使用标准格式，避免根据 URL 或模型名
     * 做不可靠推断。
     */
    static Formatter<OpenAIMessage, OpenAIResponse, OpenAIRequest> resolveProviderFormatter(
            String providerId) {
        String normalizedProviderId = providerId == null
                ? ""
                : providerId.trim().toLowerCase(Locale.ROOT);
        return switch (normalizedProviderId) {
            case "deepseek" -> new DeepSeekFormatter();
            case "glm" -> new GLMFormatter();
            case "kimi", "moonshot" -> new KimiFormatter();
            case "minimax" -> new MiniMaxFormatter();
            default -> new OpenAIChatFormatter();
        };
    }

    public Map<String, Object> getGenerationParameters(String providerId) {
        return generationParameters.getOrDefault(providerId, Map.of());
    }

    /** Pin generation configuration before any model work; permissions and circuit breakers remain live. */
    @Override
    public synchronized void freezeExecutionModels(com.agentinvest.agent.core.model.AnalysisContext context) {
        if (context.getFrozenProviderIds() != null) return;
        for (AgentRole role : List.of(AgentRole.RESEARCHER, AgentRole.TECHNICAL_ANALYST,
                AgentRole.SENTIMENT_ANALYST, AgentRole.PORTFOLIO_MANAGER)) {
            context.pinModel(role.getCode(), () -> resolveRoutedInvocation(context.getStrategyId(), role));
        }
        var providers = availableProviderIds();
        for (String provider : providers) {
            for (AgentRole role : List.of(AgentRole.DEBATER_1, AgentRole.DEBATER_2, AgentRole.DEBATER_3)) {
                context.pinModel("direct:" + provider + ":" + role.getCode(), () -> new RoutedInvocation(
                        getModelByProviderId(provider, role), provider, modelNames.get(provider), false,
                        getGenerationParameters(provider)));
            }
        }
        context.setFrozenProviderIds(List.copyOf(providers));
    }

    @Override
    public synchronized RoutedInvocation resolveRoutedInvocation(Long strategyId, AgentRole role) {
        SmartRoutedModel sm = getSmartRoutedModel(strategyId, role, false);
        return new RoutedInvocation(
                decorateModel(sm.model(), sm.providerId(), role),
                sm.providerId(),
                sm.modelName(),
                sm.isFallback(), getGenerationParameters(sm.providerId()), sm.fallbackReason());
    }

    /**
     * 获取 AgentScope Model（经智能路由与健康过滤，与 {@link #getProviderId} / {@link #getModelName} 一致）
     */
    @Override
    public Model getModel(Long strategyId, AgentRole role) {
        return resolveRoutedInvocation(strategyId, role).model();
    }

    /**
     * 智能获取 Model（基于延迟、可用性和成本）
     */
    public SmartRoutedModel getSmartRoutedModel(Long strategyId, AgentRole role, boolean preferLowLatency) {
        if (!hasAvailableModel()) {
            throw new BusinessException(ResultCode.LLM_NOT_CONFIGURED, LLM_SETUP_USER_HINT);
        }
        String configuredProviderId = resolveProviderId(strategyId, role);
        if (configuredProviderId != null && models.containsKey(configuredProviderId)
                && smartRoutingService.isProviderHealthy(configuredProviderId)) {
            return new SmartRoutedModel(
                    models.get(configuredProviderId),
                    configuredProviderId,
                    modelNames.get(configuredProviderId),
                    false
            );
        }

        String smartProviderId = smartRoutingService.selectBestProvider(
                new LinkedHashSet<>(availableProviderIds()), role, preferLowLatency);
        if (smartProviderId != null && models.containsKey(smartProviderId)) {
            boolean isFallback = !smartProviderId.equals(configuredProviderId);
            if (isFallback) {
                log.info("llm_smart_routing_fallback configured={} selected={} role={}",
                        configuredProviderId, smartProviderId, role != null ? role.getCode() : "null");
            }
            return new SmartRoutedModel(
                    models.get(smartProviderId),
                    smartProviderId,
                    modelNames.get(smartProviderId),
                    isFallback, configuredProviderId == null ? "NO_CONFIGURED_PROVIDER"
                            : !models.containsKey(configuredProviderId) ? "CONFIGURED_PROVIDER_UNAVAILABLE"
                            : "CONFIGURED_PROVIDER_UNHEALTHY"
            );
        }

        throw new BusinessException(
                ResultCode.LLM_PROVIDER_UNAVAILABLE,
                "所有已配置的 LLM Provider 当前均不可用，请稍后重试");
    }

    /**
     * 记录 LLM 调用成功
     */
    public void recordSuccess(String providerId, long latencyMs) {
        smartRoutingService.recordSuccess(providerId, latencyMs);
    }

    /**
     * 记录 LLM 调用失败
     */
    public void recordFailure(String providerId) {
        smartRoutingService.recordFailure(providerId);
    }

    /**
     * 获取所有提供者状态
     */
    public List<LLMSmartRoutingService.ProviderStatus> getAllProviderStatus() {
        return smartRoutingService.getAllProviderStatus(
                new LinkedHashSet<>(availableProviderIds()));
    }

    /**
     * 智能路由结果
     */
    public record SmartRoutedModel(
            Model model,
            String providerId,
            String modelName,
            boolean isFallback, String fallbackReason
    ) {
        public SmartRoutedModel(Model model, String providerId, String modelName, boolean isFallback) {
            this(model, providerId, modelName, isFallback, isFallback ? "UNKNOWN" : "NONE");
        }
    }

    @Override
    public String getProviderId(Long strategyId, AgentRole role) {
        return resolveRoutedInvocation(strategyId, role).providerId();
    }

    @Override
    public String getModelName(Long strategyId, AgentRole role) {
        return resolveRoutedInvocation(strategyId, role).modelName();
    }

    /**
     * 解析 Provider ID
     */
    private String resolveProviderId(Long strategyId, AgentRole role) {
        String agentProvider = strategyLlmRoutingService.resolveAgentProviderId(
                strategyId,
                role != null ? role.getCode() : null
        );
        if (agentProvider != null && models.containsKey(agentProvider)) {
            return agentProvider;
        }

        String strategyDefaultProvider = strategyLlmRoutingService.resolveStrategyDefaultProviderId(strategyId);
        if (strategyDefaultProvider != null && models.containsKey(strategyDefaultProvider)) {
            return strategyDefaultProvider;
        }
        return defaultProvider;
    }

    /**
     * 获取默认模型名称
     */
    private String getDefaultModelName() {
        if (models.containsKey(defaultProvider)) {
            return modelNames.get(defaultProvider);
        }
        if (models.containsKey("deepseek")) {
            return modelNames.get("deepseek");
        }
        if (models.containsKey("glm")) {
            return modelNames.get("glm");
        }
        if (models.containsKey("openai")) {
            return modelNames.get("openai");
        }
        return "unknown";
    }

    /**
     * 检查是否有可用的模型
     */
    @Override
    public boolean hasAvailableModel() {
        return !models.isEmpty();
    }

    @Override
    public int availableProviderCount() {
        return models.size();
    }

    @Override
    public List<String> availableProviderIds() {
        List<String> ordered = new ArrayList<>();
        for (String providerId : providerOrder) {
            if (models.containsKey(providerId)) {
                ordered.add(providerId);
            }
        }
        models.keySet().stream()
                .filter(providerId -> !ordered.contains(providerId))
                .sorted()
                .forEach(ordered::add);
        return List.copyOf(ordered);
    }

    @Override
    public synchronized List<ProviderOption> availableProviderOptions() {
        return availableProviderIds().stream()
                .map(id -> new ProviderOption(id, modelNames.get(id)))
                .toList();
    }

    @Override
    public String setupUserHint() {
        return LLM_SETUP_USER_HINT;
    }

    /**
     * 获取所有可用的 Provider
     */
    public Set<String> getAvailableProviders() {
        return new LinkedHashSet<>(availableProviderIds());
    }

    /**
     * 按 providerId 直接获取 Model 实例（辩论模式专用）。
     * 跳过策略级路由链和智能路由，直接按 provider_id 查找已注册的 Model。
     */
    public Model getModelByProviderId(String providerId) {
        return getModelByProviderId(providerId, null);
    }

    public Model getModelByProviderId(String providerId, AgentRole role) {
        OpenAIChatModel model = models.get(providerId);
        if (model == null) {
            throw new BusinessException(ResultCode.LLM_NOT_CONFIGURED,
                    "Provider not found: " + providerId);
        }
        return decorateModel(model, providerId, role);
    }

    public String getModelNameByProviderId(String providerId) {
        return modelNames.getOrDefault(providerId, "unknown");
    }

    private record ProviderConfigBO(
            String providerId,
            String modelName,
            String apiKey,
            String baseUrl,
            double temperature,
            int maxTokens
    ) {}

    public <T> T executeWithResilience(String providerId, Supplier<T> supplier) {
        return resilienceDecorator.executeWithResilience(providerId, null, supplier);
    }

    /**
     * 执行 LLM 调用，带分级熔断保护
     */
    @Override
    public <T> T executeWithResilience(String providerId, AgentRole role, Supplier<T> supplier) {
        return resilienceDecorator.executeWithResilience(providerId, role, supplier);
    }

    public Model decorateModel(Model model, String providerId, AgentRole role) {
        return new ResilientAgentScopeModel(
                model, providerId, role, resilienceDecorator, smartRoutingService);
    }

    /**
     * 检查熔断器状态
     */
    public boolean isCircuitBreakerOpen(String providerId) {
        return resilienceDecorator.isCircuitBreakerOpen(providerId);
    }

    /**
     * 获取熔断器指标
     */
    public LlmResilienceDecorator.CircuitBreakerMetrics getCircuitBreakerMetrics(String providerId) {
        return resilienceDecorator.getCircuitBreakerMetrics(providerId);
    }
}
