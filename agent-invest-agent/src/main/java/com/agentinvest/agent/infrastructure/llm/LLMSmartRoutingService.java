package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentRole;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * LLM 提供者智能路由服务
 * 基于延迟、可用性和成本进行智能路由
 */
@Slf4j
@Service
public class LLMSmartRoutingService {

    // 性能指标窗口大小
    private static final int LATENCY_WINDOW_SIZE = 20;
    // 高延迟阈值（毫秒）
    private static final long HIGH_LATENCY_THRESHOLD_MS = 30000;
    // Agent 角色对应的推荐模型能力等级
    private static final Map<AgentRole, ModelTier> ROLE_MODEL_TIER = Map.of(
            AgentRole.RESEARCHER, ModelTier.STRONG,
            AgentRole.PORTFOLIO_MANAGER, ModelTier.STRONG,
            AgentRole.TECHNICAL_ANALYST, ModelTier.FAST,
            AgentRole.SENTIMENT_ANALYST, ModelTier.FAST
    );

    @org.springframework.beans.factory.annotation.Autowired
    private ModelRoutingMetadata modelMetadata = new ModelRoutingMetadata();
    private final Map<String, String> registeredModels = new ConcurrentHashMap<>();
    private final java.time.Clock clock;
    private static final long SAMPLE_TTL_MS = 300_000;

    public void registerModel(String provider, String model) {
        String previous = registeredModels.put(provider, model);
        if (!java.util.Objects.equals(previous, model)) metricsMap.remove(provider);
    }

    private ModelRoutingMetadata.Entry metadata(String provider) {
        return modelMetadata.find(provider, registeredModels.get(provider));
    }

    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final Map<String, ProviderMetrics> metricsMap = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public LLMSmartRoutingService(CircuitBreakerRegistry circuitBreakerRegistry) {
        this(circuitBreakerRegistry, java.time.Clock.systemUTC());
    }

    LLMSmartRoutingService(CircuitBreakerRegistry registry, java.time.Clock clock) {
        this.circuitBreakerRegistry = registry;
        this.clock = clock;
    }

    /**
     * 智能选择最优提供者
     * 
     * @param availableProviders 可用的提供者列表
     * @param role Agent 角色
     * @param preferLowLatency 是否优先选择低延迟
     * @return 推荐的提供者 ID
     */
    public String selectBestProvider(Set<String> availableProviders, AgentRole role, boolean preferLowLatency) {
        if (availableProviders == null || availableProviders.isEmpty()) {
            return null;
        }

        // 过滤掉熔断器开启的提供者
        List<String> healthyProviders = availableProviders.stream()
                .filter(this::isProviderHealthy)
                .toList();

        if (healthyProviders.isEmpty()) {
            log.warn("llm_all_providers_unhealthy availableProviders={}", availableProviders);
            return null;
        }

        // 根据角色获取推荐的模型等级
        ModelTier preferredTier = role != null ? ROLE_MODEL_TIER.getOrDefault(role, ModelTier.STANDARD) : ModelTier.STANDARD;

        // 计算每个提供者的综合评分
        Map<String, Double> scores = new HashMap<>();
        String bestProvider = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (String providerId : healthyProviders) {
            double score = calculateProviderScore(providerId, preferredTier, preferLowLatency);
            scores.put(providerId, score);
            if (score > bestScore) {
                bestProvider = providerId;
                bestScore = score;
            }
        }

        log.debug("llm_smart_routing_selected provider={} role={} preferredTier={} scores={}",
                bestProvider, role != null ? role.getCode() : "null", preferredTier, scores);

        return bestProvider;
    }

    /**
     * 计算提供者评分
     * 评分越高越优先
     */
    private double calculateProviderScore(String providerId, ModelTier preferredTier, boolean preferLowLatency) {
        double score = 100.0;

        // 1. 模型等级匹配度（40 分）
        var configured = metadata(providerId);
        ModelTier providerTier = configured == null ? ModelTier.UNKNOWN : configured.getTier();
        if (providerTier == preferredTier) {
            score += 40;
        } else if (providerTier.ordinal() > preferredTier.ordinal()) {
            // 能力超过需求，略微加分
            score += 20;
        }

        // 2. 延迟评分（30 分）
        ProviderMetrics metrics = metricsMap.get(providerId);
        if (metrics != null && metrics.hasLatencySamples()) {
            long avgLatency = metrics.getAverageLatency();
            if (avgLatency < 5000) {
                score += 30;
            } else if (avgLatency < 15000) {
                score += 20;
            } else if (avgLatency < HIGH_LATENCY_THRESHOLD_MS) {
                score += 10;
            }
            // 如果优先低延迟，额外加权
            if (preferLowLatency && avgLatency < 10000) {
                score += 15;
            }
        } else {
            // 没有指标数据，给予中等分数
            score += 15;
        }

        // 3. 成本评分（20 分）- 成本越低分数越高
        double costWeight = configured == null || configured.getCostWeight() == null ? 0.5 : configured.getCostWeight();
        score += (1.0 - costWeight) * 20;

        // 4. 成功率评分（10 分）
        if (metrics != null) {
            double successRate = metrics.getSuccessRate();
            score += successRate * 10;
        }

        return score;
    }

    /**
     * 检查提供者是否健康
     */
    public boolean isProviderHealthy(String providerId) {
        try {
            // 检查熔断器状态
            CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(providerId);
            if (cb.getState() == CircuitBreaker.State.OPEN) {
                return false;
            }
            // 检查关键角色的熔断器
            CircuitBreaker criticalCb = circuitBreakerRegistry.circuitBreaker(providerId + "-critical");
            if (criticalCb.getState() == CircuitBreaker.State.OPEN) {
                return false;
            }
        } catch (RuntimeException ex) {
            // 熔断器不存在，认为健康
        }

        // 延迟只影响排序，不永久排除来源；过期样本不再参与评分。
        return true;
    }

    /**
     * 获取备用提供者
     */
    public String getFallbackProvider(Set<String> availableProviders, String excludeProvider) {
        return availableProviders.stream()
                .filter(p -> !p.equals(excludeProvider))
                .filter(this::isProviderHealthy)
                .min(Comparator.comparingLong(this::getProviderLatency))
                .orElse(null);
    }

    /**
     * 记录调用成功
     */
    public void recordSuccess(String providerId, long latencyMs) {
        ProviderMetrics metrics = metricsMap.computeIfAbsent(providerId, k -> new ProviderMetrics());
        metrics.recordSuccess(latencyMs);
    }

    /**
     * 记录调用失败
     */
    public void recordFailure(String providerId) {
        ProviderMetrics metrics = metricsMap.computeIfAbsent(providerId, k -> new ProviderMetrics());
        metrics.recordFailure();
    }

    /**
     * 获取提供者延迟
     */
    public long getProviderLatency(String providerId) {
        ProviderMetrics metrics = metricsMap.get(providerId);
        return metrics != null ? metrics.getAverageLatency() : Long.MAX_VALUE;
    }

    /**
     * 获取所有提供者状态
     */
    public List<ProviderStatus> getAllProviderStatus(Set<String> providers) {
        return providers.stream()
                .map(this::getProviderStatus)
                .collect(Collectors.toList());
    }

    /**
     * 获取单个提供者状态
     */
    public ProviderStatus getProviderStatus(String providerId) {
        ProviderMetrics metrics = metricsMap.get(providerId);
        boolean healthy = isProviderHealthy(providerId);
        
        String circuitBreakerState = "UNKNOWN";
        try {
            CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(providerId);
            circuitBreakerState = cb.getState().name();
        } catch (RuntimeException ex) {
            log.debug("llm_provider_circuit_breaker_status_unavailable provider={} error={}",
                    providerId, ex.getMessage(), ex);
        }

        return new ProviderStatus(
                providerId,
                healthy,
                circuitBreakerState,
                metrics != null && metrics.hasLatencySamples() ? metrics.getAverageLatency() : 0,
                metrics != null ? metrics.successCount.get() : 0,
                metrics != null ? metrics.failureCount.get() : 0,
                metrics != null ? metrics.getSuccessRate() : 0.0,
                metadata(providerId) == null ? "UNKNOWN" : metadata(providerId).getTier().name(),
                metadata(providerId) == null ? null : metadata(providerId).getCostWeight()
        );
    }

    /**
     * 模型能力等级
     */
    public enum ModelTier {
        UNKNOWN,
        FAST,       // 快速/轻量模型
        STANDARD,   // 标准模型
        STRONG      // 强能力模型（GPT-5.4, DeepSeek-V4）
    }

    /**
     * 提供者状态
     */
    public record ProviderStatus(
            String providerId,
            boolean healthy,
            String circuitBreakerState,
            long avgLatencyMs,
            long successCount,
            long failureCount,
            double successRate,
            String modelTier,
            Double costWeight
    ) {}

    /**
     * 提供者指标
     */
    private class ProviderMetrics {
        private long lastSuccessAt;
        private final AtomicLong successCount = new AtomicLong(0);
        private final AtomicLong failureCount = new AtomicLong(0);
        private final LinkedList<Long> latencyWindow = new LinkedList<>();

        synchronized void recordSuccess(long latencyMs) {
            if (!hasLatencySamples()) latencyWindow.clear();
            lastSuccessAt = clock.millis();
            successCount.incrementAndGet();
            
            // 维护滑动窗口
            latencyWindow.addLast(latencyMs);
            while (latencyWindow.size() > LATENCY_WINDOW_SIZE) {
                latencyWindow.removeFirst();
            }
        }

        void recordFailure() {
            failureCount.incrementAndGet();
        }

        long getAverageLatency() {
            synchronized (this) {
                if (!hasLatencySamples()) {
                    return Long.MAX_VALUE;
                }
                return (long) latencyWindow.stream()
                        .mapToLong(Long::longValue)
                        .average()
                        .orElse(Long.MAX_VALUE);
            }
        }

        synchronized boolean hasLatencySamples() {
            return !latencyWindow.isEmpty() && clock.millis() - lastSuccessAt < SAMPLE_TTL_MS;
        }

        double getSuccessRate() {
            long total = successCount.get() + failureCount.get();
            if (total == 0) {
                return 1.0;
            }
            return (double) successCount.get() / total;
        }
    }
}
