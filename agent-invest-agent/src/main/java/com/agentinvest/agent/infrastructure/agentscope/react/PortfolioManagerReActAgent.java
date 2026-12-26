package com.agentinvest.agent.infrastructure.agentscope.react;

import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.infrastructure.agentscope.AgentScopeModelAdapter;
import com.agentinvest.agent.infrastructure.llm.LLMProviderManager;
import com.agentinvest.agent.infrastructure.llm.LlmUsageLogService;
import com.agentinvest.agent.core.model.*;
import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.agent.core.model.debate.DebaterResult;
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
 * 投资组合经理 ReActAgent（AgentScope 版本）
 *
 * 综合研究员、技术分析师、舆情分析师的核心论点，
 * 进行风险评估并给出最终投资决策建议。
 * 无需调用工具，直接基于上游论点进行综合判断。
 */
@Slf4j
@Component("portfolioManagerReActAgent")
public class PortfolioManagerReActAgent extends BaseAgent {

    private static final int MAX_REACT_ITERS = 3;

    private final AgentScopeModelAdapter modelAdapter;
    private final PromptTemplateManager operationalPromptTemplateManager;

    public PortfolioManagerReActAgent(
            LLMProviderManager llmProviderManager,
            PromptTemplateManager promptTemplateManager,
            LlmUsageLogService llmUsageLogService,
            AgentScopeModelAdapter modelAdapter,
            AgentStateStore agentStateStore
    ) {
        super(AgentRole.PORTFOLIO_MANAGER, llmProviderManager, promptTemplateManager, llmUsageLogService,
                agentStateStore);
        this.modelAdapter = modelAdapter;
        this.operationalPromptTemplateManager = promptTemplateManager;
    }

    @Override
    public AgentOutput analyze(AnalysisContext context, Consumer<AgentMessage> messageConsumer) {
        long startTime = System.currentTimeMillis();
        Consumer<AgentMessage> safeConsumer = messageConsumer != null ? messageConsumer : msg -> {};
        RoutedInvocation modelInvocation = null;

        try {
            safeConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.RUNNING));

            Toolkit toolkit = new Toolkit();

            // 技能注入：单 Skill 直注 prompt，多 Skill 走 AgentScope v2 动态技能加载
            var skillInjection = resolveSkillInjection(toolkit, buildSysPrompt(context), context);

            modelInvocation = modelAdapter.createRoutedModel(
                    context, AgentRole.PORTFOLIO_MANAGER);

            ReActAgent.Builder reactBuilder = ReActAgent.builder()
                    .name("PortfolioManager-" + context.getStockCode())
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

            log.info("portfolio_manager_react_agent_start stockCode={}", context.getStockCode());

            ReactStreamResult streamResult = executeReactStreamWithUsage(reactAgent, msg, safeConsumer, context);

            AgentOutput output = buildSuccessOutput(streamResult.text(), startTime);
            applyProviderUsage(output, streamResult.usage());
            safeConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.COMPLETED));

            return output;

        } catch (Exception ex) {
            return handleAnalysisError(context, ex, startTime, safeConsumer, modelInvocation);
        }
    }

    private String buildSysPrompt(AnalysisContext context) {
        boolean hasDebateResults = hasValidDebateResults(context);

        if (hasDebateResults) {
            return buildJudgeSysPrompt(context);
        }
        StringBuilder sb = new StringBuilder(promptTemplateManager.getPrompt(role, context));
        String positionSection = buildPositionSection(context);
        if (positionSection != null) {
            sb.append("\n\n").append(positionSection);
        }
        if (context.getResearcherCoreThesis() != null) {
            sb.append("\n\n## 研究员核心论点\n").append(context.getResearcherCoreThesis());
        }
        if (context.getTechnicalCoreThesis() != null) {
            sb.append("\n\n## 技术分析核心论点\n").append(context.getTechnicalCoreThesis());
        }
        if (context.getSentimentCoreThesis() != null) {
            sb.append("\n\n## 舆情核心论点\n").append(context.getSentimentCoreThesis());
        }
        if (context.getResearchFreshnessLevel() != null) {
            sb.append("\n\n## 时效性限制\n");
            sb.append("研究时效等级：").append(context.getResearchFreshnessLevel()).append("\n");
        }
        if (Boolean.FALSE.equals(context.getStrongRecommendationAllowed())) {
            sb.append("强结论许可：false（禁止输出强烈看多/强烈看空）\n");
        }

        String memory = context.formatMemoryForPrompt();
        if (memory != null) {
            sb.append(memory);
        }

        return sb.toString();
    }

    private boolean hasValidDebateResults(AnalysisContext context) {
        List<DebateRound> history = context.getDebateHistory();
        if (history == null || history.isEmpty()) return false;
        return history.stream()
                .flatMap(r -> r.getResults().stream())
                .anyMatch(DebaterResult::isUsable);
    }

    /**
     * 构建持仓信息 prompt 片段，无持仓时返回 null。
     */
    private String buildPositionSection(AnalysisContext context) {
        if (context.getCostPrice() == null) {
            log.info("pm_position_section_skipped stockCode={} costPrice=null", context.getStockCode());
            return null;
        }
        log.info("pm_position_section_injected stockCode={} costPrice={}", context.getStockCode(), context.getCostPrice());
        StringBuilder sb = new StringBuilder();
        sb.append("## 持仓信息\n");
        sb.append(String.format("- 成本价：%.2f\n", context.getCostPrice().doubleValue()));
        if (context.getVolume() != null) {
            sb.append(String.format("- 持仓数量：%d 股\n", context.getVolume()));
        }
        if (context.getUnrealizedPnlPercent() != null) {
            sb.append(String.format("- 浮盈比例：%.2f%%\n", context.getUnrealizedPnlPercent().doubleValue()));
        }
        sb.append("\n【关键约束 — 持仓感知】\n");
        sb.append("用户当前持有该股票，你的建议必须基于持仓视角而非空仓视角：\n");
        sb.append("1. 操作建议必须从「加仓/减仓/继续持有/清仓」中选择，禁止使用「买入/卖出/中性/持有」等空仓视角用语\n");
        sb.append("2. 止损价必须基于成本价 ").append(String.format("%.2f", context.getCostPrice().doubleValue())).append(" 元计算，而非技术支撑位\n");
        sb.append("3. 必须明确提及当前浮盈/浮亏状态及对决策的影响\n");
        sb.append("4. 给出基于持仓量的仓位管理建议（如：可减仓 1/3、建议全部止盈等）\n");
        return sb.toString();
    }

    /**
     * 辩论仲裁模式：PM 充当 Judge，综合多位辩手的多轮论点给出最终裁决。
     */
    private String buildJudgeSysPrompt(AnalysisContext context) {
        StringBuilder researchData = new StringBuilder();
        if (context.getResearcherCoreThesis() != null) {
            researchData.append("### 研究员报告\n").append(context.getResearcherCoreThesis()).append("\n\n");
        }
        if (context.getTechnicalCoreThesis() != null) {
            researchData.append("### 技术分析\n").append(context.getTechnicalCoreThesis()).append("\n\n");
        }
        if (context.getSentimentCoreThesis() != null) {
            researchData.append("### 舆情分析\n").append(context.getSentimentCoreThesis()).append("\n\n");
        }

        String positionSection = buildPositionSection(context);
        StringBuilder debateHistory = new StringBuilder();
        List<DebateRound> history = context.getDebateHistory();
        for (DebateRound round : history) {
            debateHistory.append("### 第 ").append(round.getRoundNumber()).append(" 轮\n\n");
            for (DebaterResult result : round.getResults()) {
                if (!result.isUsable()) {
                    continue;
                }
                debateHistory.append("**").append(result.getDebaterId()).append(" / ")
                        .append(result.getProviderLabel()).append("**");
                if (result.getStance() != null) {
                    debateHistory.append("（").append(result.getStance()).append("，");
                    debateHistory.append("信心度：").append(result.getConfidence() != null
                            ? String.format("%.0f%%", result.getConfidence() * 100) : "未知").append("）");
                }
                debateHistory.append("\n");
                if (result.getCoreArgument() != null) {
                    debateHistory.append(result.getCoreArgument()).append("\n\n");
                }
            }
        }

        String memory = context.formatMemoryForPrompt();
        boolean hasPosition = context.getCostPrice() != null;
        String stopLossRule = hasPosition
                ? "基于成本价 " + String.format("%.2f", context.getCostPrice().doubleValue()) + " 元计算"
                : "风险控制位";
        return operationalPromptTemplateManager.renderPrompt(
                PromptTemplateManager.PORTFOLIO_JUDGE,
                Map.of(
                        "research_data", researchData.toString(),
                        "position_section", positionSection != null ? positionSection : "",
                        "debate_history", debateHistory.toString(),
                        "degradation_section", context.getDegradationReason() != null
                                ? "## 降级说明\n" + context.getDegradationReason() : "",
                        "freshness_section", context.getResearchFreshnessLevel() != null
                                ? "## 时效性限制\n研究时效等级：" + context.getResearchFreshnessLevel() : "",
                        "recommendation_constraint", Boolean.FALSE.equals(context.getStrongRecommendationAllowed())
                                ? "强结论许可：false（禁止输出强烈看多/强烈看空）" : "",
                        "memory_section", memory != null ? memory : "",
                        "action_options", hasPosition
                                ? "[加仓/减仓/继续持有/清仓]（用户已持仓，禁止空仓视角）"
                                : "[强烈买入/买入/中性/卖出/强烈卖出]",
                        "stop_loss_rule", stopLossRule), context);
    }

    private String buildUserMessage(AnalysisContext context) {
        StringBuilder sb = new StringBuilder();
        String stockDesc = context.getStockDescription();

        sb.append("请综合所有分析，给出 ").append(stockDesc).append(" 的最终投资决策建议，输出适合右侧投研讨论区的结论摘要。\n\n");

        if (context.getUserQuery() != null && !context.getUserQuery().isBlank()) {
            sb.append("用户问题：").append(context.getUserQuery()).append("\n\n");
        }

        sb.append("请先给操作建议、风险等级、目标价/止损价和置信度，再用分角色观点各一句解释。全文保持 220~320 字，避免写成完整研报。");

        sb.append("\n\n").append(operationalPromptTemplateManager.renderPrompt(
                PromptTemplateManager.PORTFOLIO_EVIDENCE_CONTRACT,
                Map.of("quote_evidence", com.agentinvest.agent.util.JsonUtils.toJsonSilently(
                                com.agentinvest.agent.core.model.QuoteEvidenceFacts.collect(context)),
                        "missing_roles", String.join(", ", context.missingResearchRoles())), context));
        return sb.toString();
    }
}
