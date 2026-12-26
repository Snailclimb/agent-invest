package com.agentinvest.agent.infrastructure.agentscope.react;

import com.agentinvest.agent.core.port.ExternalToolResolverPort;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.core.port.ToolRegistrationPort;
import com.agentinvest.agent.infrastructure.agentscope.AgentScopeModelAdapter;
import com.agentinvest.agent.infrastructure.agentscope.AgentScopeToolkitFactory;
import com.agentinvest.agent.core.tool.AgentToolIds;
import com.agentinvest.agent.infrastructure.llm.LLMProviderManager;
import com.agentinvest.agent.infrastructure.llm.LlmUsageLogService;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.application.prompt.PromptTemplateManager;
import com.agentinvest.agent.core.agent.BaseAgent;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 技术分析师 ReActAgent（AgentScope 版本）
 *
 * 相比原 TechnicalAnalystAgent（静态 Prompt 注入），本实现让 Agent 自主调用工具：
 * - get_stock_quote：查询实时价格和基本行情
 * - get_kline_data：获取历史 K 线（支持日/周/月线）
 * - get_technical_indicators：计算 MA/MACD/RSI/布林带等技术指标
 *
 * 保持与 BaseAgent 的兼容接口，可替换 TechnicalAnalystAgent 注入到 ExecutionStrategy。
 *
 * 设计模式：装饰器（在 BaseAgent 基础上增加 ReAct 能力）
 */
@Slf4j
@Component("technicalAnalystReActAgent")
public class TechnicalAnalystReActAgent extends BaseAgent {

    private static final int MAX_REACT_ITERS = 8;

    private final AgentScopeModelAdapter modelAdapter;
    private final ToolRegistrationPort toolRegistrationPort;
    private final ExternalToolResolverPort externalToolResolverPort;
    private final PromptTemplateManager operationalPromptManager;

    public TechnicalAnalystReActAgent(
            LLMProviderManager llmProviderManager,
            PromptTemplateManager promptTemplateManager,
            LlmUsageLogService llmUsageLogService,
            AgentScopeModelAdapter modelAdapter,
            ToolRegistrationPort toolRegistrationPort,
            ExternalToolResolverPort externalToolResolverPort,
            AgentStateStore agentStateStore
    ) {
        super(AgentRole.TECHNICAL_ANALYST, llmProviderManager, promptTemplateManager, llmUsageLogService,
                agentStateStore);
        this.modelAdapter = modelAdapter;
        this.toolRegistrationPort = toolRegistrationPort;
        this.externalToolResolverPort = externalToolResolverPort;
        this.operationalPromptManager = promptTemplateManager;
    }

    @Override
    public AgentOutput analyze(AnalysisContext context, Consumer<AgentMessage> messageConsumer) {
        long startTime = System.currentTimeMillis();
        Consumer<AgentMessage> safeConsumer = messageConsumer != null ? messageConsumer : msg -> {};
        RoutedInvocation modelInvocation = null;

        try {
            safeConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.RUNNING));

            // 构建技术分析工具集
            Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                    toolRegistrationPort,
                    java.util.List.of(AgentToolIds.STOCK_QUOTE, AgentToolIds.KLINE, AgentToolIds.TECHNICAL_INDICATOR),
                    externalToolResolverPort.resolveExternalTools(context, role));

            // 技能注入：单 Skill 直注 prompt，多 Skill 走 AgentScope v2 动态技能加载
            var skillInjection = resolveSkillInjection(toolkit, buildTechnicalSysPrompt(context), context);

            // 创建模型并保留本次实际路由信息，用于 usage 记录
            modelInvocation = modelAdapter.createRoutedModel(
                    context, AgentRole.TECHNICAL_ANALYST);

            // 构建 ReActAgent
            ReActAgent.Builder reactBuilder = ReActAgent.builder()
                    .name("TechnicalAnalyst-" + context.getStockCode())
                    .sysPrompt(skillInjection.enhancedPrompt())
                    .model(modelInvocation.model())
                    .toolkit(toolkit)
                    .maxIters(MAX_REACT_ITERS)
                    .modelExecutionConfig(defaultModelExecutionConfig())
                    .toolExecutionConfig(defaultToolExecutionConfig());
            configureReactRuntime(reactBuilder, skillInjection, context, modelInvocation);

            ReActAgent reactAgent = reactBuilder.build();

            // 构建用户任务消息
            String userMessage = buildUserMessage(context);
            Msg msg = Msg.builder().textContent(userMessage).build();

            log.info("technical_analyst_react_agent_start stockCode={} traceId={}",
                    context.getStockCode(), context.getTraceId());

            ReactStreamResult streamResult = executeReactStreamWithUsage(reactAgent, msg, safeConsumer, context);

            AgentOutput output = buildSuccessOutput(streamResult.text(), startTime);
            applyProviderUsage(output, streamResult.usage());
            safeConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.COMPLETED));

            log.info("technical_analyst_react_agent_done stockCode={} durationMs={}",
                    context.getStockCode(), output.getDurationMs());

            return output;

        } catch (Exception ex) {
            return handleAnalysisError(context, ex, startTime, safeConsumer, modelInvocation);
        }
    }

    /**
     * 构建技术分析系统提示词，注入研究员核心论点（如有）
     */
    private String buildTechnicalSysPrompt(AnalysisContext context) {
        String base = operationalPromptManager.getPrompt(role, context);
        String upstreamContext = operationalPromptManager.renderPrompt(
                PromptTemplateManager.TECHNICAL_ANALYST_CONTEXT,
                Map.of("researcher_context_section", researcherContext(context)), context);
        String security = operationalPromptManager.getPrompt(PromptTemplateManager.TOOL_RESULT_SECURITY, context);
        return base + "\n\n" + upstreamContext + "\n\n" + security;
    }

    /**
     * 构建用户任务消息
     */
    private String buildUserMessage(AnalysisContext context) {
        String stockDesc = context.getStockName() != null
                ? context.getStockName() + "（" + context.getStockCode() + "）"
                : context.getStockCode();
        return operationalPromptManager.renderPrompt(
                PromptTemplateManager.TECHNICAL_ANALYST_TASK,
                Map.of(
                        "stock_description", stockDesc != null ? stockDesc : "",
                        "stock_code", context.getStockCode() != null ? context.getStockCode() : "",
                        "user_query_section", userQuerySection(context)), context);
    }

    private String researcherContext(AnalysisContext context) {
        return context.getResearcherCoreThesis() == null || context.getResearcherCoreThesis().isBlank()
                ? "暂无可用的研究员核心论点。"
                : context.getResearcherCoreThesis();
    }

    private String userQuerySection(AnalysisContext context) {
        return context.getUserQuery() != null && !context.getUserQuery().isBlank()
                ? "用户问题：" + context.getUserQuery() + "\n"
                : "";
    }
}
