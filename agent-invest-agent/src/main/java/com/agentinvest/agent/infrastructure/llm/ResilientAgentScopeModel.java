package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import com.agentinvest.agent.core.model.AnalysisBudgetException;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.util.List;
import java.util.concurrent.TimeUnit;
import reactor.core.publisher.Flux;

/**
 * Model decorator that applies provider-specific Resilience4j policies to AgentScope streams.
 */
public class ResilientAgentScopeModel implements Model {

    private final Model delegate;
    private final String providerId;
    private final AgentRole role;
    private final LlmResilienceDecorator resilienceDecorator;
    private final LLMSmartRoutingService smartRoutingService;
    private final AnalysisExecutionBudget budget;

    public ResilientAgentScopeModel(Model delegate,
                                    String providerId,
                                    AgentRole role,
                                    LlmResilienceDecorator resilienceDecorator,
                                    LLMSmartRoutingService smartRoutingService) {
        this(delegate, providerId, role, resilienceDecorator, smartRoutingService, null);
    }

    private ResilientAgentScopeModel(Model delegate, String providerId, AgentRole role,
                                    LlmResilienceDecorator resilienceDecorator,
                                    LLMSmartRoutingService smartRoutingService, AnalysisExecutionBudget budget) {
        this.delegate = delegate;
        this.providerId = providerId;
        this.role = role;
        this.resilienceDecorator = resilienceDecorator;
        this.smartRoutingService = smartRoutingService;
        this.budget = budget;
    }

    public ResilientAgentScopeModel withBudget(AnalysisExecutionBudget executionBudget) {
        return new ResilientAgentScopeModel(delegate, providerId, role, resilienceDecorator,
                smartRoutingService, executionBudget);
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        // SDK 模型内部重试也须关闭，覆盖直接调用（没有 ReAct 执行配置）的入口。
        GenerateOptions singleAttemptOptions = GenerateOptions.mergeOptions(
                GenerateOptions.builder().executionConfig(io.agentscope.core.model.ExecutionConfig.builder()
                        .maxAttempts(1).build()).build(), options);
        Flux<ChatResponse> stream = Flux.defer(() -> {
            long startedAt = System.nanoTime();
            Flux<ChatResponse> attempts = budget == null
                    ? resilienceDecorator.decorateFlux(providerId, role,
                            () -> delegate.stream(messages, tools, singleAttemptOptions))
                    : resilienceDecorator.decorateFlux(providerId, role,
                            () -> delegate.stream(messages, tools, singleAttemptOptions), budget);
            return attempts
                    .doOnComplete(() -> smartRoutingService.recordSuccess(
                            providerId,
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)))
                    .doOnError(error -> {
                        if (!(error instanceof AnalysisBudgetException)) smartRoutingService.recordFailure(providerId);
                    });
        });
        return budget == null ? stream : budget.guard(stream);
    }

    @Override
    public String getModelName() {
        return delegate.getModelName();
    }

    @Override
    public boolean supportsNativeStructuredOutput() {
        return delegate.supportsNativeStructuredOutput();
    }
}
