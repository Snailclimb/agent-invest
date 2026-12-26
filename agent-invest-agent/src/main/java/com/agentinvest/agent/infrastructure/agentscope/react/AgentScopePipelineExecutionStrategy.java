package com.agentinvest.agent.infrastructure.agentscope.react;

import com.agentinvest.agent.application.AgentFactory;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.agent.BaseAgent;
import com.agentinvest.agent.core.strategy.ExecutionStrategy;
import com.agentinvest.agent.infrastructure.agentscope.SupplementalAgentRunner;
import com.agentinvest.common.util.StringUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * AgentScope 流水线执行策略
 *
 * 相比原 PipelineExecutionStrategy：
 * 1. 跳过 DataPrepareChain：ReActAgent 通过工具自主获取数据，无需预加载
 * 2. 使用 AgentScope ReActAgent 变体（已注册到 AgentFactory）
 * 3. 保留流水线执行顺序：研究员→技术/舆情分析→投资经理
 *
 * 通过 agent.mode=agentscope 配置激活，与原 PIPELINE 策略并存。
 */
@Slf4j
@Component
public class AgentScopePipelineExecutionStrategy implements ExecutionStrategy {

    public static final String STRATEGY_NAME = "AGENTSCOPE_PIPELINE";
    private final AgentFactory agentFactory;
    private final ExecutionEventPublisher eventPublisher;
    private final SupplementalAgentRunner supplementalAgentRunner;

    @Autowired
    public AgentScopePipelineExecutionStrategy(
            AgentFactory agentFactory,
            ExecutionEventPublisher eventPublisher,
            SupplementalAgentRunner supplementalAgentRunner) {
        this.agentFactory = agentFactory;
        this.eventPublisher = eventPublisher;
        this.supplementalAgentRunner = supplementalAgentRunner;
    }

    @Override
    public void execute(AnalysisContext context, Consumer<AgentMessage> messageConsumer) {
        log.info("agentscope_pipeline_start sessionId={} stockCode={}",
                context.getSessionId(), context.getStockCode());

        Consumer<AgentMessage> safeMessageConsumer = messageConsumer != null ? messageConsumer : msg -> {};
        // 线程安全包装：确保并行阶段不会同时写入 SSE emitter
        Consumer<AgentMessage> threadSafeConsumer = msg -> {
            synchronized (safeMessageConsumer) {
                safeMessageConsumer.accept(msg);
            }
        };

        List<String> targetRoles = context.getTargetRoles();
        boolean targeted = targetRoles != null && !targetRoles.isEmpty();

        // 自动补全依赖链：PM 依赖全部上游 Agent 的 coreThesis
        if (targeted && targetRoles.contains(AgentRole.PORTFOLIO_MANAGER.getCode())) {
            List<String> expanded = new ArrayList<>(targetRoles);
            for (String dep : List.of(
                    AgentRole.RESEARCHER.getCode(),
                    AgentRole.TECHNICAL_ANALYST.getCode(),
                    AgentRole.SENTIMENT_ANALYST.getCode())) {
                if (!expanded.contains(dep)) {
                    expanded.add(dep);
                }
            }
            targetRoles = expanded;
            log.info("agentscope_pipeline_deps_expanded sessionId={} targetRoles={}",
                    context.getSessionId(), expanded);
        }

        if (targeted) {
            log.info("agentscope_pipeline_targeted sessionId={} targetRoles={}",
                    context.getSessionId(), targetRoles);
        }

        // 1. 研究员阶段（自主通过工具获取行情、研报、新闻）
        if (!targeted || targetRoles.contains(AgentRole.RESEARCHER.getCode())) {
            context.setPhase(AnalysisContext.ExecutionPhase.RESEARCHER_RUNNING);
            executeAgent(AgentRole.RESEARCHER, context, threadSafeConsumer);
        }

        // 2. 补充分析阶段（默认并发 2，可通过配置降为 1）
        context.setPhase(AnalysisContext.ExecutionPhase.PARALLEL_ANALYSIS_RUNNING);
        executeSupplementalAnalysis(context, threadSafeConsumer, targeted ? targetRoles : null);
        context.checkExecutionBudget();

        // 3. 投资经理阶段（综合决策 + 风险评估）
        if (!targeted || targetRoles.contains(AgentRole.PORTFOLIO_MANAGER.getCode())) {
            boolean hasResearcher = StringUtils.isNotBlank(context.getResearcherCoreThesis());
            boolean hasTechnical = StringUtils.isNotBlank(context.getTechnicalCoreThesis());
            boolean hasSentiment = StringUtils.isNotBlank(context.getSentimentCoreThesis());
            if (hasResearcher && (hasTechnical || hasSentiment)) {
                context.setPhase(AnalysisContext.ExecutionPhase.PORTFOLIO_MANAGER_RUNNING);
                executeAgent(AgentRole.PORTFOLIO_MANAGER, context, threadSafeConsumer);
            } else {
                markPortfolioManagerSkipped(context, threadSafeConsumer, hasResearcher, hasTechnical, hasSentiment);
            }
        }

        context.setPhase(AnalysisContext.ExecutionPhase.COMPLETED);
        log.info("agentscope_pipeline_complete sessionId={}", context.getSessionId());
    }

    @Override
    public String getStrategyName() {
        return STRATEGY_NAME;
    }

    @Override
    public String getDescription() {
        return "AgentScope 流水线模式（ReActAgent）：研究员→并行分析→投资经理，Agent 自主调用工具获取数据";
    }

    private void executeAgent(AgentRole role, AnalysisContext context,
                               Consumer<AgentMessage> messageConsumer) {
        context.checkExecutionBudget();
        context.markAgentRunning(role);
        eventPublisher.publishAgentStart(role, context);

        try {
            BaseAgent agent = agentFactory.getAgent(role);
            AgentOutput output = agent.analyze(context, messageConsumer);
            if (output != null) {
                context.addAgentOutput(role, output);
            }

            // Always persist the output — the LLM call has already been paid for.
            // Skip the completion/failure handling if interrupted, but don't discard the result.
            if (output != null && !Thread.currentThread().isInterrupted()) {
                if (output.getStatus() == AgentOutput.AgentStatus.COMPLETED) {
                    context.markAgentCompleted(role, output);
                    eventPublisher.publishAgentComplete(role, output);
                } else {
                    String errorMsg = output.getErrorMessage();
                    context.markAgentFailed(role, errorMsg);
                    eventPublisher.publishAgentError(role, new RuntimeException(errorMsg));
                }
            } else if (output != null) {
                log.warn("agentscope_pipeline_agent_interrupted role={} sessionId={}",
                        role.getCode(), context.getSessionId());
            }
        } catch (Exception ex) {
            context.markAgentFailed(role, ex.getMessage());
            eventPublisher.publishAgentError(role, ex);
            log.warn("agentscope_pipeline_agent_failed role={} sessionId={} message={}",
                    role.getCode(), context.getSessionId(), ex.getMessage());
        }
    }

    private void executeSupplementalAnalysis(AnalysisContext context,
                                             Consumer<AgentMessage> messageConsumer,
                                             List<String> allowedRoles) {
        AgentRole[] supplementalRoles = {
            AgentRole.TECHNICAL_ANALYST,
            AgentRole.SENTIMENT_ANALYST
        };

        List<AgentRole> rolesToRun = Arrays.stream(supplementalRoles)
                .filter(r -> allowedRoles == null || allowedRoles.contains(r.getCode()))
                .toList();

        if (rolesToRun.isEmpty()) {
            return;
        }

        supplementalAgentRunner.run(
                "pipeline",
                context,
                rolesToRun,
                role -> executeAgent(role, context, messageConsumer));
    }

    private void markPortfolioManagerSkipped(AnalysisContext context,
                                             Consumer<AgentMessage> messageConsumer,
                                             boolean hasResearcher, boolean hasTechnical, boolean hasSentiment) {
        String errorMessage = "上游分析结果不足，跳过投资经理综合决策："
                + "研究员结论必须存在，技术分析或舆情分析至少需要一个成功。";
        context.markAgentFailed(AgentRole.PORTFOLIO_MANAGER, errorMessage);
        RuntimeException ex = new RuntimeException(errorMessage);
        eventPublisher.publishAgentError(AgentRole.PORTFOLIO_MANAGER, ex);
        messageConsumer.accept(AgentMessage.error(AgentRole.PORTFOLIO_MANAGER, errorMessage));
        log.warn("portfolio_manager_skipped sessionId={} stockCode={} researcherReady={} technicalReady={} sentimentReady={}",
                context.getSessionId(),
                context.getStockCode(),
                hasResearcher, hasTechnical, hasSentiment);
    }

}
