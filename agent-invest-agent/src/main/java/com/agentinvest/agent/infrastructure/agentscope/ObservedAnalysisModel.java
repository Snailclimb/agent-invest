package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.LlmInvocationTrace;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.InvocationKind;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import com.agentinvest.agent.infrastructure.llm.ResilientAgentScopeModel;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;

/** 每次订阅独立 trace；包在预算外层，记录失败、取消和零 attempt 的本地拒绝。 */
@Slf4j
public final class ObservedAnalysisModel implements Model {
    private final AnalysisContext analysisContext;
    private final Model delegate;
    private final Long userId;
    private final String sessionId;
    private final AgentRole role;
    private final RoutedInvocation invocation;
    private final InvocationKind kind;
    private final LlmUsageRecorderPort recorder;

    public ObservedAnalysisModel(RoutedInvocation invocation, AnalysisContext context, AgentRole role,
                                 InvocationKind kind, LlmUsageRecorderPort recorder) {
        this.invocation = invocation;
        this.analysisContext = context;
        this.userId = context == null ? null : context.getUserId();
        this.sessionId = context == null ? null : context.getSessionId();
        this.role = role;
        this.kind = kind;
        this.recorder = recorder;
        Model model = invocation.model();
        // 内置 Provider 在韧性准入后记录 attempt；自定义裸模型在实际 stream 入口记录。
        this.delegate = AnalysisBudgetModel.bind(model instanceof ResilientAgentScopeModel
                ? model : new TracedModel(model), context);
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return Flux.defer(() -> {
            var trace = new LlmInvocationTrace();
            long startedAt = System.nanoTime();
            if (analysisContext != null) {
                var audit = analysisContext.getExecutionAudit();
                java.util.Map<String, Object> parameters = new java.util.TreeMap<>(invocation.generationParameters());
                if (options != null) {
                    if (options.getTemperature() != null) parameters.put("temperature", options.getTemperature());
                    if (options.getMaxTokens() != null) parameters.put("maxTokens", options.getMaxTokens());
                    if (options.getMaxCompletionTokens() != null) parameters.put("maxCompletionTokens", options.getMaxCompletionTokens());
                    if (options.getThinkingBudget() != null) parameters.put("thinkingBudget", options.getThinkingBudget());
                    if (options.getTopK() != null) parameters.put("topK", options.getTopK());
                    if (options.getFrequencyPenalty() != null) parameters.put("frequencyPenalty", options.getFrequencyPenalty());
                    if (options.getPresencePenalty() != null) parameters.put("presencePenalty", options.getPresencePenalty());
                    if (options.getAdditionalBodyParams() != null && !options.getAdditionalBodyParams().isEmpty())
                        audit.incomplete("CUSTOM_MODEL_OPTIONS_NOT_CAPTURED");
                    if (options.getTopP() != null) parameters.put("topP", options.getTopP());
                    if (options.getSeed() != null) parameters.put("seed", options.getSeed());
                    if (options.getReasoningEffort() != null) parameters.put("reasoningEffort", options.getReasoningEffort());
                }
                audit.captureText("model:" + trace.callId(), "role=" + role + ";provider=" + invocation.providerId()
                        + ";model=" + invocation.modelName() + ";fallback=" + invocation.fallbackUsed()
                        + ";fallbackReason=" + invocation.fallbackReason() + ";parameters=" + parameters);
                if (invocation.fallbackUsed() && "UNKNOWN".equals(invocation.fallbackReason()))
                    audit.incomplete("FALLBACK_REASON_UNKNOWN");
                if (parameters.isEmpty()) audit.incomplete("MODEL_PARAMETERS_UNKNOWN");
            }
            var recorded = new AtomicBoolean();
            var usage = new AtomicReference<TokenUsage>();
            return Flux.defer(() -> delegate.stream(messages, tools, options))
                    .doOnNext(response -> {
                        if (response.getUsage() != null) {
                            usage.set(AgentScopeUsageMapper.toTokenUsage(response.getUsage()));
                        }
                    })
                    .doOnComplete(() -> record(recorded, trace, startedAt, "COMPLETED", null, usage.get()))
                    .doOnError(error -> record(recorded, trace, startedAt, "FAILED",
                            error.getClass().getSimpleName(), usage.get()))
                    // 先让取消传播到源，再收尾记账；终态回调与取消竞争时最多记录一次。
                    .doFinally(signal -> {
                        if (signal == SignalType.CANCEL) {
                            record(recorded, trace, startedAt, "CANCELLED", "Cancellation", usage.get());
                        }
                    })
                    .contextWrite(context -> context.put(LlmInvocationTrace.class, trace));
        });
    }

    private void record(AtomicBoolean recorded, LlmInvocationTrace trace, long startedAt,
                        String status, String errorType, TokenUsage usage) {
        if (!recorded.compareAndSet(false, true)) return;
        if (analysisContext != null && (usage == null || trace.failedAttempts() > 0))
            analysisContext.getExecutionAudit().incomplete("USAGE_INCOMPLETE");
        if (recorder == null) return;
        try {
            recorder.recordModelInvocation(new ModelInvocationRecordCommand(userId, sessionId, role, kind,
                    trace.callId(), trace.attempts(), trace.failedAttempts(), invocation.providerId(),
                    invocation.modelName(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
                    status, errorType, usage, invocation.fallbackUsed()));
        } catch (RuntimeException error) {
            // 记账失败不进入模型重试，也不把已成功的角色改成失败。不写 prompt 或供应商错误正文。
            log.warn("analysis_model_usage_record_failed callId={} sessionId={} kind={} errorType={}",
                    trace.callId(), sessionId, kind, error.getClass().getSimpleName());
        }
    }

    @Override public String getModelName() { return delegate.getModelName(); }
    @Override public boolean supportsNativeStructuredOutput() { return delegate.supportsNativeStructuredOutput(); }

    private record TracedModel(Model model) implements Model {
        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            return Flux.deferContextual(context -> {
                LlmInvocationTrace trace = context.get(LlmInvocationTrace.class);
                trace.startAttempt();
                var singleAttempt = GenerateOptions.mergeOptions(GenerateOptions.builder()
                        .executionConfig(io.agentscope.core.model.ExecutionConfig.builder().maxAttempts(1).build())
                        .build(), options);
                return Flux.defer(() -> model.stream(messages, tools, singleAttempt))
                        .doOnError(error -> trace.failAttempt());
            });
        }

        @Override public String getModelName() { return model.getModelName(); }
        @Override public boolean supportsNativeStructuredOutput() { return model.supportsNativeStructuredOutput(); }
    }
}
