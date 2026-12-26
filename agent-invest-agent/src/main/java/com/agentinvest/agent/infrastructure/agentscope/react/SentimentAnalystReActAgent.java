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
 * 舆情分析师 ReActAgent（AgentScope 版本）
 *
 * 通过工具自主获取个股舆情数据，专注于股吧热帖和散户情绪分析。
 * 工具：get_stock_sentiment、get_stock_guba_hot_comments、get_stock_quote
 */
@Slf4j
@Component("sentimentAnalystReActAgent")
public class SentimentAnalystReActAgent extends BaseAgent {

    private static final int MAX_REACT_ITERS = 6;

    private final AgentScopeModelAdapter modelAdapter;
    private final ToolRegistrationPort toolRegistrationPort;
    private final ExternalToolResolverPort externalToolResolverPort;
    private final PromptTemplateManager operationalPromptManager;

    public SentimentAnalystReActAgent(
            LLMProviderManager llmProviderManager,
            PromptTemplateManager promptTemplateManager,
            LlmUsageLogService llmUsageLogService,
            AgentScopeModelAdapter modelAdapter,
            ToolRegistrationPort toolRegistrationPort,
            ExternalToolResolverPort externalToolResolverPort,
            AgentStateStore agentStateStore
    ) {
        super(AgentRole.SENTIMENT_ANALYST, llmProviderManager, promptTemplateManager, llmUsageLogService,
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

            Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                    toolRegistrationPort,
                    java.util.List.of(AgentToolIds.SENTIMENT, AgentToolIds.STOCK_QUOTE),
                    externalToolResolverPort.resolveExternalTools(context, role));

            // 技能注入：单 Skill 直注 prompt，多 Skill 走 AgentScope v2 动态技能加载
            var skillInjection = resolveSkillInjection(toolkit, buildSysPrompt(context), context);

            modelInvocation = modelAdapter.createRoutedModel(
                    context, AgentRole.SENTIMENT_ANALYST);

            ReActAgent.Builder reactBuilder = ReActAgent.builder()
                    .name("SentimentAnalyst-" + context.getStockCode())
                    .sysPrompt(skillInjection.enhancedPrompt())
                    .model(modelInvocation.model())
                    .toolkit(toolkit)
                    .maxIters(MAX_REACT_ITERS)
                    .modelExecutionConfig(defaultModelExecutionConfig())
                    .toolExecutionConfig(defaultToolExecutionConfig());
            configureReactRuntime(reactBuilder, skillInjection, context, modelInvocation);

            ReActAgent reactAgent = reactBuilder.build();

            String userMessage = buildUserMessage(context);
            Msg msg = Msg.builder().textContent(userMessage).build();

            log.info("sentiment_analyst_react_agent_start stockCode={}", context.getStockCode());

            ReactStreamResult streamResult = executeReactStreamWithUsage(reactAgent, msg, safeConsumer, context);

            AgentOutput output = buildSuccessOutput(streamResult.text(), startTime);
            applyProviderUsage(output, streamResult.usage());
            safeConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.COMPLETED));

            return output;

        } catch (Exception ex) {
            return handleAnalysisError(context, ex, startTime, safeConsumer, modelInvocation);
        }
    }

    private String buildUserMessage(AnalysisContext context) {
        String stockDesc = context.getStockName() != null
                ? context.getStockName() + "（" + context.getStockCode() + "）"
                : context.getStockCode();

        return operationalPromptManager.renderPrompt(
                PromptTemplateManager.SENTIMENT_ANALYST_TASK,
                Map.of(
                        "stock_description", stockDesc != null ? stockDesc : "",
                        "stock_code", context.getStockCode() != null ? context.getStockCode() : "",
                        "user_query_section", userQuerySection(context)), context);
    }

    private String buildSysPrompt(AnalysisContext context) {
        return operationalPromptManager.getPrompt(role, context)
                + "\n\n"
                + operationalPromptManager.getPrompt(PromptTemplateManager.TOOL_RESULT_SECURITY, context);
    }

    private String userQuerySection(AnalysisContext context) {
        return context.getUserQuery() != null && !context.getUserQuery().isBlank()
                ? "用户问题：" + context.getUserQuery() + "\n"
                : "";
    }
}
