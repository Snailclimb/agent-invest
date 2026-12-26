package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;
import com.agentinvest.common.monitor.RuntimeObservations.Quality;
import static com.agentinvest.common.monitor.RuntimeObservations.outcome;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.LlmUsageQualitySummary;
import com.agentinvest.agent.core.port.LlmUsageQueryPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.DirectInvocationRecordCommand;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.UsageRecordCommand;
import com.agentinvest.agent.infrastructure.persistence.entity.LlmUsageLogEntity;
import com.agentinvest.agent.infrastructure.persistence.mapper.LlmUsageLogMapper;
import com.agentinvest.agent.infrastructure.persistence.mapper.LlmUsageLogMapper.QualitySummaryRow;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * LLM 调用统计服务
 */
@Service
public class LlmUsageLogService extends ServiceImpl<LlmUsageLogMapper, LlmUsageLogEntity>

        implements LlmUsageRecorderPort, LlmUsageQueryPort {
    @org.springframework.beans.factory.annotation.Autowired
    private ModelRoutingMetadata modelMetadata = new ModelRoutingMetadata();
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private static final BigDecimal ONE_THOUSAND = new BigDecimal("1000");
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    @Value("${app.llm.usage.chars-per-token:1.5}")
    private double charsPerToken;

    @Value("${app.llm.cost.deepseek.input-per-1k:0.001}")
    private BigDecimal deepseekInputCostPer1k;

    @Value("${app.llm.cost.deepseek.output-per-1k:0.002}")
    private BigDecimal deepseekOutputCostPer1k;

    @Value("${app.llm.cost.glm.input-per-1k:0.002}")
    private BigDecimal glmInputCostPer1k;

    @Value("${app.llm.cost.glm.output-per-1k:0.004}")
    private BigDecimal glmOutputCostPer1k;

    @Value("${app.llm.cost.openai.input-per-1k:0.005}")
    private BigDecimal openaiInputCostPer1k;

    @Value("${app.llm.cost.openai.output-per-1k:0.015}")
    private BigDecimal openaiOutputCostPer1k;

    public LlmUsageLogService(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.meterRegistryProvider = meterRegistryProvider;
    }

    @Override
    public void record(UsageRecordCommand command) {
        AnalysisContext context = command.context();
        AgentRole role = command.role();
        ResolvedUsage usage = resolveAgentOutputUsage(context, command.output());
        LlmUsageLogEntity entity = LlmUsageLogEntity.builder()
                .userId(context != null ? context.getUserId() : null)
                .sessionId(context != null ? context.getSessionId() : null)
                .requestKind("STOCK_ANALYSIS")
                .recordScope("ROLE_SUMMARY")
                .agentRole(role != null ? role.getCode() : null)
                .providerId(command.providerId())
                .modelName(command.modelName())
                .inputTokens(usage.inputTokens())
                .outputTokens(usage.outputTokens())
                .costEstimate(estimateCost(command.providerId(), command.modelName(), usage.inputTokens(), usage.outputTokens()))
                .durationMs(command.durationMs() != null ? command.durationMs().intValue() : null)
                .status(command.status())
                .errorMessage(command.errorMessage())
                .fallbackUsed(command.fallbackUsed())
                .usageEstimated(usage.estimated())
                .usageMethod(usage.method())
                .createdAt(LocalDateTime.now())
                .build();
        save(entity);
        recordMetrics(entity);
    }

    @Override
    public void recordDirectInvocation(DirectInvocationRecordCommand command) {
        AnalysisContext context = command.context();
        AgentRole role = command.role();
        ResolvedUsage usage = "FAILED".equals(command.status()) || "CANCELLED".equals(command.status())
                ? new ResolvedUsage(null, null, true, LlmUsageRecorderPort.USAGE_METHOD_UNKNOWN_INCOMPLETE)
                : resolveDirectUsage(command.inputText(), command.outputText(), command.providerUsage());
        LlmUsageLogEntity entity = LlmUsageLogEntity.builder()
                .userId(context != null ? context.getUserId() : null)
                .sessionId(context != null ? context.getSessionId() : null)
                .requestKind("STOCK_ANALYSIS")
                .recordScope("DIRECT_CALL")
                .agentRole(role != null ? role.getCode() : null)
                .providerId(command.providerId())
                .modelName(command.modelName())
                .inputTokens(usage.inputTokens())
                .outputTokens(usage.outputTokens())
                .costEstimate(estimateCost(command.providerId(), command.modelName(), usage.inputTokens(), usage.outputTokens()))
                .durationMs(command.durationMs() != null ? command.durationMs().intValue() : null)
                .status(command.status())
                .errorMessage(command.errorMessage())
                .fallbackUsed(command.fallbackUsed())
                .usageEstimated(usage.estimated())
                .usageMethod(usage.method())
                .createdAt(LocalDateTime.now())
                .build();
        applyTokenBreakdown(entity, command.providerUsage());
        save(entity);
        recordMetrics(entity);
    }

    @Override
    public void recordModelInvocation(ModelInvocationRecordCommand command) {
        TokenUsage tokens = command.providerUsage();
        // 流成功不等于所有尝试费用完整；缺失 usage 不再用角色最终正文猜测多轮输入。
        boolean complete = "COMPLETED".equals(command.status()) && command.failedAttemptCount() == 0
                && command.attemptCount() == 1 && tokens != null
                && tokens.inputTokens() != null && tokens.outputTokens() != null
                && tokens.inputTokens() >= 0 && tokens.outputTokens() >= 0;
        LlmUsageLogEntity entity = LlmUsageLogEntity.builder()
                .userId(command.userId()).sessionId(command.sessionId())
                .requestKind(command.kind().name()).recordScope("MODEL_CALL")
                .callId(command.callId()).attemptCount(command.attemptCount())
                .failedAttemptCount(command.failedAttemptCount())
                .agentRole(command.role() == null ? null : command.role().getCode())
                .providerId(command.providerId()).modelName(command.modelName())
                .inputTokens(complete ? tokens.inputTokens() : null)
                .outputTokens(complete ? tokens.outputTokens() : null)
                .costEstimate(complete ? estimateCost(command.providerId(), command.modelName(), tokens.inputTokens(), tokens.outputTokens()) : null)
                .durationMs((int) Math.min(Integer.MAX_VALUE, Math.max(0, command.durationMs())))
                .status(command.status()).errorMessage(command.errorType()).fallbackUsed(command.fallbackUsed())
                .usageEstimated(!complete).usageMethod(complete ? USAGE_METHOD_PROVIDER : USAGE_METHOD_UNKNOWN_INCOMPLETE)
                .createdAt(LocalDateTime.now()).build();
        applyTokenBreakdown(entity, tokens);
        observeModel(entity);
        try {
            if (!save(entity)) throw new IllegalStateException("LLM model usage was not saved");
        } catch (RuntimeException error) {
            MeterRegistry registry = meterRegistryProvider.getIfAvailable();
            if (registry != null) registry.counter("agentinvest.llm.usage_record_failures",
                    "request_kind", command.kind().name()).increment();
            throw error;
        }
        recordMetrics(entity);
    }

    @Override
    public void recordRequestInvocation(RequestInvocationRecordCommand command) {
        // 重试成功也无法补全之前失败尝试的 usage，不能把最后一次响应当作整个调用的费用。
        ResolvedUsage usage = "FAILED".equals(command.status()) || "CANCELLED".equals(command.status())
                || command.failedAttemptCount() > 0
                ? new ResolvedUsage(null, null, true, USAGE_METHOD_UNKNOWN_INCOMPLETE)
                : resolveDirectUsage(command.inputText(), command.outputText(), command.providerUsage());
        LlmUsageLogEntity entity = LlmUsageLogEntity.builder()
                .userId(command.userId())
                .requestKind("MARKET_NEWS")
                .recordScope("REQUEST_CALL")
                .requestId(command.requestId())
                .callId(command.callId())
                .attemptCount(command.attemptCount())
                .failedAttemptCount(command.failedAttemptCount())
                .agentRole(AgentRole.RESEARCHER.getCode())
                .providerId(command.providerId())
                .modelName(command.modelName())
                .inputTokens(usage.inputTokens())
                .outputTokens(usage.outputTokens())
                .costEstimate(estimateCost(command.providerId(), command.modelName(), usage.inputTokens(), usage.outputTokens()))
                .durationMs(command.durationMs() != null ? command.durationMs().intValue() : null)
                .status(command.status())
                .errorMessage(command.errorMessage())
                .fallbackUsed(command.fallbackUsed())
                .usageEstimated(usage.estimated())
                .usageMethod(usage.method())
                .createdAt(LocalDateTime.now())
                .build();
        applyTokenBreakdown(entity, command.providerUsage());
        observeModel(entity);
        if (!save(entity)) {
            throw new IllegalStateException("LLM request usage was not saved");
        }
        recordMetrics(entity);
    }

    @Override
    public List<LlmUsageQualitySummary> getQualitySummaries(LocalDateTime startTime, LocalDateTime endTime) {
        return selectQualitySummaryRows(startTime, endTime).stream()
                .map(this::buildQualitySummary)
                .toList();
    }

    protected List<QualitySummaryRow> selectQualitySummaryRows(LocalDateTime startTime, LocalDateTime endTime) {
        return baseMapper.selectQualitySummaries(startTime, endTime);
    }

    private LlmUsageQualitySummary buildQualitySummary(QualitySummaryRow row) {
        long callCount = value(row.getCallCount());
        long successCount = value(row.getSuccessCount());
        long failureCount = value(row.getFailureCount());
        long fallbackCount = value(row.getFallbackCount());
        long estimatedCallCount = value(row.getEstimatedCallCount());
        long providerUsageCallCount = value(row.getProviderUsageCallCount());
        long unknownUsageCallCount = value(row.getUnknownUsageCallCount());
        long unknownCostCallCount = value(row.getUnknownCostCallCount());
        BigDecimal avgDurationMs = decimal(row.getAvgDurationMs(), 2);
        BigDecimal totalCost = unknownCostCallCount > 0 ? null : decimal(row.getCostEstimate(), 4);
        BigDecimal successRate = callCount == 0 ? BigDecimal.ZERO :
                BigDecimal.valueOf(successCount)
                        .divide(BigDecimal.valueOf(callCount), 4, RoundingMode.HALF_UP);
        return new LlmUsageQualitySummary(
                tagValue(row.getProviderId()),
                tagValue(row.getModelName()),
                tagValue(row.getAgentRole()),
                callCount,
                successCount,
                failureCount,
                fallbackCount,
                successRate,
                avgDurationMs,
                value(row.getInputTokens()),
                value(row.getOutputTokens()),
                totalCost,
                estimatedCallCount,
                providerUsageCallCount,
                estimatedCallCount > 0 || unknownUsageCallCount > 0,
                unknownUsageCallCount > 0 ? USAGE_METHOD_UNKNOWN_INCOMPLETE
                        : resolveUsageMethod(estimatedCallCount, providerUsageCallCount),
                unknownUsageCallCount,
                unknownCostCallCount
        );
    }

    private ResolvedUsage resolveAgentOutputUsage(AnalysisContext context, AgentOutput output) {
        if (output != null && output.getStatus() == AgentOutput.AgentStatus.FAILED) {
            return new ResolvedUsage(null, null, true, LlmUsageRecorderPort.USAGE_METHOD_UNKNOWN_INCOMPLETE);
        }
        if (hasProviderUsage(output)) {
            return new ResolvedUsage(
                    value(output.getInputTokens()),
                    value(output.getOutputTokens()),
                    false,
                    providerMethod(output.getUsageMethod()));
        }
        return new ResolvedUsage(
                estimateInputTokens(context),
                estimateTokens(output != null ? output.getFullOutput() : null),
                true,
                    LlmUsageRecorderPort.USAGE_METHOD_CHAR_ESTIMATE);
    }

    private ResolvedUsage resolveDirectUsage(String inputText, String outputText, TokenUsage providerUsage) {
        if (providerUsage != null && providerUsage.inputTokens() != null
                && providerUsage.outputTokens() != null
                && providerUsage.inputTokens() >= 0 && providerUsage.outputTokens() >= 0) {
            return new ResolvedUsage(
                    value(providerUsage.inputTokens()),
                    value(providerUsage.outputTokens()),
                    false,
                LlmUsageRecorderPort.USAGE_METHOD_PROVIDER);
        }
        return new ResolvedUsage(
                estimateTokens(inputText),
                estimateTokens(outputText),
                true,
                LlmUsageRecorderPort.USAGE_METHOD_CHAR_ESTIMATE);
    }

    /** 只保存完整供应商用量中的明细，不能用末次响应给失败/重试调用补全账单。 */
    private void applyTokenBreakdown(LlmUsageLogEntity entity, TokenUsage usage) {
        if (usage == null || !Boolean.FALSE.equals(entity.getUsageEstimated())
                || !USAGE_METHOD_PROVIDER.equals(entity.getUsageMethod())) return;
        entity.setCachedTokens(validBreakdown(usage.cachedTokens(), entity.getInputTokens()));
        entity.setCacheCreationTokens(validBreakdown(usage.cacheCreationTokens(), entity.getInputTokens()));
        entity.setReasoningTokens(validBreakdown(usage.reasoningTokens(), entity.getOutputTokens()));
        entity.setToolUsePromptTokens(validBreakdown(usage.toolUsePromptTokens(), entity.getInputTokens()));
    }

    private Integer validBreakdown(Integer value, Integer total) {
        // 不修造供应商数据；异常明细留空，仍可保存合法总量。
        return value != null && total != null && value >= 0 && value <= total ? value : null;
    }

    private boolean hasProviderUsage(AgentOutput output) {
        return output != null
                && Boolean.FALSE.equals(output.getUsageEstimated())
                && output.getInputTokens() != null
                && output.getOutputTokens() != null;
    }

    private String providerMethod(String usageMethod) {
        return usageMethod == null || usageMethod.isBlank() ? LlmUsageRecorderPort.USAGE_METHOD_PROVIDER : usageMethod;
    }

    private String resolveUsageMethod(long estimatedCallCount, long providerUsageCallCount) {
        if (estimatedCallCount > 0 && providerUsageCallCount > 0) {
            return LlmUsageRecorderPort.USAGE_METHOD_MIXED;
        }
        if (providerUsageCallCount > 0) {
            return LlmUsageRecorderPort.USAGE_METHOD_PROVIDER;
        }
        return LlmUsageRecorderPort.USAGE_METHOD_CHAR_ESTIMATE;
    }

    private Integer estimateInputTokens(AnalysisContext context) {
        if (context == null) {
            return 0;
        }
        StringBuilder text = new StringBuilder();
        append(text, context.getUserQuery());
        append(text, context.getStockDescription());
        append(text, context.getResearcherCoreThesis());
        append(text, context.getTechnicalCoreThesis());
        append(text, context.getSentimentCoreThesis());
        append(text, context.formatMemoryForPrompt());
        return estimateTokens(text.toString());
    }

    private Integer estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        double divisor = charsPerToken > 0 ? charsPerToken : 1.5D;
        return (int) Math.ceil(text.length() / divisor);
    }

    private void append(StringBuilder builder, String value) {
        if (value != null && !value.isBlank()) {
            builder.append(value).append('\n');
        }
    }

    private BigDecimal estimateCost(String providerId, String modelName, Integer inputTokens, Integer outputTokens) {
        if (inputTokens == null || outputTokens == null) return null;
        var configured = modelMetadata.find(providerId, modelName);
        BigDecimal inputCost = configured != null && configured.getInputPer1k() != null
                ? configured.getInputPer1k() : costPer1k(providerId, true);
        BigDecimal outputCost = configured != null && configured.getOutputPer1k() != null
                ? configured.getOutputPer1k() : costPer1k(providerId, false);
        if (inputCost == null || outputCost == null) return null;
        BigDecimal input = BigDecimal.valueOf(inputTokens)
                .multiply(inputCost)
                .divide(ONE_THOUSAND, 8, RoundingMode.HALF_UP);
        BigDecimal output = BigDecimal.valueOf(outputTokens)
                .multiply(outputCost)
                .divide(ONE_THOUSAND, 8, RoundingMode.HALF_UP);
        return input.add(output).setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal costPer1k(String providerId, boolean input) {
        String normalized = providerId == null ? "" : providerId.toLowerCase();
        if (normalized.contains("deepseek")) {
            return input ? deepseekInputCostPer1k : deepseekOutputCostPer1k;
        }
        if (normalized.contains("glm") || normalized.contains("zhipu")) {
            return input ? glmInputCostPer1k : glmOutputCostPer1k;
        }
        if (normalized.contains("openai") || normalized.contains("gpt")) {
            return input ? openaiInputCostPer1k : openaiOutputCostPer1k;
        }
        return null;
    }

    private void observeModel(LlmUsageLogEntity entity) {
        if (observations == null) return;
        Outcome result = outcome(entity.getStatus());
        if (result == Outcome.FAILED && entity.getErrorMessage() != null
                && entity.getErrorMessage().toLowerCase(java.util.Locale.ROOT).contains("timeout")) result = Outcome.TIMEOUT;
        observations.record("MODEL_CALL".equals(entity.getRecordScope()) ? Signal.MODEL : Signal.NEWS_MODEL,
                result, entity.getDurationMs() == null ? -1 : entity.getDurationMs(),
                entity.getAttemptCount() == null ? 0 : Math.max(0, entity.getAttemptCount() - 1), null);
    }

    private void recordMetrics(LlmUsageLogEntity entity) {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        if (registry == null) {
            return;
        }
        // provider/model 是可运营配置，不进入指标标签；完整关联信息保留在数据库和日志。
        String outcome = switch (entity.getStatus() == null ? "" : entity.getStatus()) {
            case "COMPLETED", "SUCCESS" -> "SUCCESS";
            case "EMPTY" -> "EMPTY";
            default -> "FAILED";
        };
        Tags tags = Tags.of("role", tagValue(entity.getAgentRole()),
                "request_kind", entity.getRequestKind(), "scope", entity.getRecordScope(), "outcome", outcome);
        Counter.builder("agentinvest.llm.calls")
                .description("LLM usage records; scope distinguishes role summaries and logical calls")
                .tags(tags).register(registry).increment();
        if (entity.getAttemptCount() != null) {
            Counter.builder("agentinvest.llm.attempts").tags(tags).register(registry)
                    .increment(entity.getAttemptCount());
            Counter.builder("agentinvest.llm.failed_attempts").tags(tags).register(registry)
                    .increment(entity.getFailedAttemptCount());
        }
        if (entity.getDurationMs() != null && entity.getDurationMs() >= 0) {
            Timer.builder("agentinvest.llm.duration")
                    .description("LLM usage scope wall-clock duration")
                    .tags(tags).register(registry).record(entity.getDurationMs(), TimeUnit.MILLISECONDS);
        }
    }

    private String tagValue(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }

    private int value(Integer value) {
        return value == null ? 0 : value;
    }

    private long value(Long value) {
        return value == null ? 0L : value;
    }

    private BigDecimal decimal(BigDecimal value, int scale) {
        return (value == null ? BigDecimal.ZERO : value).setScale(scale, RoundingMode.HALF_UP);
    }

    private record ResolvedUsage(
            Integer inputTokens,
            Integer outputTokens,
            boolean estimated,
            String method
    ) {}
}
