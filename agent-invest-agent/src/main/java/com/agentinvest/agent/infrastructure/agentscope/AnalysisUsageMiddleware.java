package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/** SDK 每次逻辑模型调用单独记录；工具轮次和最终回答不会合并成一条角色账单。 */
public record AnalysisUsageMiddleware(AnalysisContext analysisContext, AgentRole role,
                                      RoutedInvocation invocation, LlmUsageRecorderPort recorder)
        implements MiddlewareBase {
    @Override
    public Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext context, ModelCallInput input,
                                       Function<ModelCallInput, Flux<AgentEvent>> next) {
        var observed = new ObservedAnalysisModel(new RoutedInvocation(input.model(), invocation.providerId(),
                invocation.modelName(), invocation.fallbackUsed(), invocation.generationParameters(), invocation.fallbackReason()), analysisContext, role,
                LlmUsageRecorderPort.InvocationKind.STOCK_ANALYSIS, recorder);
        return next.apply(new ModelCallInput(input.messages(), input.tools(), input.options(), observed));
    }
}
