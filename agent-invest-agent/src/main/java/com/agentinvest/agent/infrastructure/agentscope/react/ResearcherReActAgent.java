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

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 研究员 ReActAgent（AgentScope 版本）
 *
 * 相比原 ResearcherAgent（静态 Prompt 注入），本实现让 Agent 自主调用工具获取数据：
 * - get_stock_quote：查询实时行情
 * - get_research_reports：查询券商研报
 * - search_stock_news：搜索最新新闻资讯
 *
 * 保持与 BaseAgent 的兼容接口，可替换 ResearcherAgent 注入到 ExecutionStrategy。
 *
 * 设计模式：装饰器（在 BaseAgent 基础上增加 ReAct 能力）
 */
@Slf4j
@Component("researcherReActAgent")
public class ResearcherReActAgent extends BaseAgent {

    private static final int MAX_REACT_ITERS = 8;

    private final AgentScopeModelAdapter modelAdapter;
    private final ToolRegistrationPort toolRegistrationPort;
    private final ExternalToolResolverPort externalToolResolverPort;
    private final PromptTemplateManager operationalPromptManager;

    public ResearcherReActAgent(
            LLMProviderManager llmProviderManager,
            PromptTemplateManager promptTemplateManager,
            LlmUsageLogService llmUsageLogService,
            AgentScopeModelAdapter modelAdapter,
            ToolRegistrationPort toolRegistrationPort,
            ExternalToolResolverPort externalToolResolverPort,
            AgentStateStore agentStateStore
    ) {
        super(AgentRole.RESEARCHER, llmProviderManager, promptTemplateManager, llmUsageLogService,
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

            // 构建工具集
            Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                    toolRegistrationPort,
                    List.of(AgentToolIds.STOCK_QUOTE, AgentToolIds.RESEARCH_REPORT, AgentToolIds.NEWS_SEARCH,
                            AgentToolIds.FINANCIAL_INDICATOR, AgentToolIds.INSTITUTIONAL_HOLDINGS),
                    externalToolResolverPort.resolveExternalTools(context, role));

            // 技能注入：单 Skill 直注 prompt，多 Skill 走 AgentScope v2 动态技能加载
            var skillInjection = resolveSkillInjection(toolkit, buildSysPrompt(context), context);

            // 创建模型并保留本次实际路由信息，用于 usage 记录
            modelInvocation = modelAdapter.createRoutedModel(
                    context, AgentRole.RESEARCHER);

            // 构建 ReActAgent
            ReActAgent.Builder reactBuilder = ReActAgent.builder()
                    .name("Researcher-" + context.getStockCode())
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

            log.info("researcher_react_agent_start stockCode={} traceId={}",
                    context.getStockCode(), context.getTraceId());

            ReactStreamResult streamResult = executeReactStreamWithUsage(reactAgent, msg, safeConsumer, context);

            AgentOutput output = buildSuccessOutput(streamResult.text(), startTime);
            applyProviderUsage(output, streamResult.usage());
            safeConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.COMPLETED));

            log.info("researcher_react_agent_done stockCode={} durationMs={}",
                    context.getStockCode(), output.getDurationMs());

            return output;

        } catch (Exception ex) {
            return handleAnalysisError(context, ex, startTime, safeConsumer, modelInvocation);
        }
    }

    /**
     * 构建系统提示词，在基础模板上追加历史记忆
     */
    private String buildSysPrompt(AnalysisContext context) {
        String base = operationalPromptManager.getPrompt(role, context);
        String security = operationalPromptManager.getPrompt(PromptTemplateManager.TOOL_RESULT_SECURITY, context);
        String memory = context.formatMemoryForPrompt();
        return memory != null
                ? base + "\n\n" + security + "\n\n" + memory
                : base + "\n\n" + security;
    }

    /**
     * 构建用户任务消息，包含分析目标和已知上下文
     *
     * 注意：此处不列举具体工具名称和调用步骤，避免模型将工具调用当作文字描述输出
     * （即避免生成 "[需调用get_stock_quote...]" 这类占位符）。
     * ReAct 框架已向模型注册了所有可用工具，由模型自主决定调用哪些工具。
     */
    private String buildUserMessage(AnalysisContext context) {
        String stockDesc = context.getStockName() != null
                ? context.getStockName() + "（" + context.getStockCode() + "）"
                : context.getStockCode();
        return operationalPromptManager.renderPrompt(
                PromptTemplateManager.RESEARCHER_TASK,
                Map.of(
                        "stock_description", stockDesc != null ? stockDesc : "",
                        "stock_code", context.getStockCode() != null ? context.getStockCode() : "",
                        "user_query_section", userQuerySection(context)), context);
    }

    private String userQuerySection(AnalysisContext context) {
        return context.getUserQuery() != null && !context.getUserQuery().isBlank()
                ? "用户问题：" + context.getUserQuery() + "\n"
                : "";
    }
}
