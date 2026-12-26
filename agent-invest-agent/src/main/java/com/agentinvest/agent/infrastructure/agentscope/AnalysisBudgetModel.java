package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import com.agentinvest.agent.infrastructure.llm.ResilientAgentScopeModel;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.util.List;
import reactor.core.publisher.Flux;

/** 显式绑定会话预算，不修改 Provider 缓存的共享 Model。 */
public final class AnalysisBudgetModel implements Model {
    private final Model delegate;
    private final AnalysisExecutionBudget budget;

    private AnalysisBudgetModel(Model delegate, AnalysisExecutionBudget budget) {
        this.delegate = delegate;
        this.budget = budget;
    }

    public static Model bind(Model model, AnalysisContext context) {
        return bind(model, context == null ? null : context.getExecutionBudget());
    }

    public static Model bind(Model model, AnalysisExecutionBudget budget) {
        if (budget == null) return model;
        if (model instanceof ResilientAgentScopeModel resilient) return resilient.withBudget(budget);
        return new AnalysisBudgetModel(model, budget);
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return budget.guard(Flux.defer(() -> {
            budget.reserveModelCall();
            var singleAttempt = GenerateOptions.mergeOptions(GenerateOptions.builder()
                    .executionConfig(io.agentscope.core.model.ExecutionConfig.builder().maxAttempts(1).build())
                    .build(), options);
            return delegate.stream(messages, tools, singleAttempt);
        }));
    }

    @Override public String getModelName() { return delegate.getModelName(); }
    @Override public boolean supportsNativeStructuredOutput() { return delegate.supportsNativeStructuredOutput(); }
}
