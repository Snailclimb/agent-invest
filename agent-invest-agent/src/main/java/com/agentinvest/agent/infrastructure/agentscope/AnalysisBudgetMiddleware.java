package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.model.AnalysisExecutionBudget;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/** 在 SDK 派发工具前整体预占，包括动态 Skill 和 MCP；保留原有权限检查。 */
public final class AnalysisBudgetMiddleware implements MiddlewareBase {
    private final AnalysisExecutionBudget budget;
    private final boolean bindModel;

    public AnalysisBudgetMiddleware(AnalysisExecutionBudget budget) {
        this(budget, true);
    }

    public AnalysisBudgetMiddleware(AnalysisExecutionBudget budget, boolean bindModel) {
        this.budget = budget;
        this.bindModel = bindModel;
    }

    @Override public int order() { return Integer.MAX_VALUE; }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext context, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        return budget.guard(Flux.defer(() -> next.apply(input)));
    }

    @Override
    public Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext context, ModelCallInput input,
                                       Function<ModelCallInput, Flux<AgentEvent>> next) {
        // 观测包装负责把预算放在 trace 内，避免裸模型重复预占，且能记录零 attempt 拒绝。
        if (!bindModel) return next.apply(input);
        return Flux.defer(() -> {
            budget.check();
            return next.apply(new ModelCallInput(input.messages(), input.tools(), input.options(),
                    AnalysisBudgetModel.bind(input.model(), budget)));
        });
    }

    @Override
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext context, ActingInput input,
                                    Function<ActingInput, Flux<AgentEvent>> next) {
        return budget.guard(Flux.defer(() -> {
            budget.reserveToolCalls(input.toolCalls().size());
            return next.apply(input);
        }));
    }
}
