package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.application.AgentFactory;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.agent.core.model.debate.DebaterOutputParser;
import com.agentinvest.agent.core.model.debate.DebaterOutputParser.ParsedDebaterOutput;
import com.agentinvest.agent.core.model.debate.DebaterOutputPresentation;
import com.agentinvest.agent.core.model.debate.DebaterResult;
import com.agentinvest.agent.core.model.debate.DebaterSlot;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import com.agentinvest.agent.core.agent.BaseAgent;
import com.agentinvest.agent.core.strategy.ExecutionStrategy;
import com.agentinvest.agent.infrastructure.llm.LLMProviderManager;
import com.agentinvest.agent.infrastructure.llm.LlmUsageLogService;
import com.agentinvest.agent.application.prompt.DebatePromptBudgetService;
import com.agentinvest.agent.application.prompt.PromptTemplateManager;
import com.agentinvest.agent.util.StreamMarkdownNormalizer;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.skill.AgentSkill;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 辩论模式执行策略
 *
 * Phase 1: 复用流水线 Agent 进行数据采集（Researcher → Technical → Sentiment）
 * Phase 2: 多模型辩论（辩手纯 Chat Completion，按 providerId 直连不同 LLM）
 * Phase 3: 仲裁综合（复用 PM Agent，切换 JUDGE prompt 模板）
 */
@Slf4j
@Component
public class DebateExecutionStrategy implements ExecutionStrategy {

    public static final String STRATEGY_NAME = "DEBATE";

    private static final AgentRole[] DEBATER_ROLES = {
            AgentRole.DEBATER_1, AgentRole.DEBATER_2, AgentRole.DEBATER_3
    };
    private static final String[] ADVERSARIAL_STANCE_KEYS = {
            PromptTemplateManager.DEBATER_STANCE_BULLISH,
            PromptTemplateManager.DEBATER_STANCE_BEARISH,
            PromptTemplateManager.DEBATER_STANCE_NEUTRAL
    };
    private static final String[] FRAMEWORK_KEYS = {
            PromptTemplateManager.DEBATER_FRAMEWORK_FUNDAMENTAL,
            PromptTemplateManager.DEBATER_FRAMEWORK_MACRO,
            PromptTemplateManager.DEBATER_FRAMEWORK_TECHNICAL
    };
    private static final long DEBATE_ROUND_TIMEOUT_SECONDS = 150L;
    private static final long LLM_STREAM_TIMEOUT_SECONDS = 120L;
    private static final int MIN_PROVIDERS_FOR_DEBATE = 2;
    private static final int MAX_DEBATERS = 3;

    private final AgentFactory agentFactory;
    private final ExecutionEventPublisher eventPublisher;
    private final LLMProviderManager llmProviderManager;
    private final PromptTemplateManager promptTemplateManager;
    private final LlmUsageLogService llmUsageLogService;
    private final SupplementalAgentRunner supplementalAgentRunner;
    private final DebaterOutputParser debaterOutputParser;
    private final DebatePromptBudgetService debatePromptBudgetService;

    public DebateExecutionStrategy(AgentFactory agentFactory,
                                   ExecutionEventPublisher eventPublisher,
                                   LLMProviderManager llmProviderManager,
                                   PromptTemplateManager promptTemplateManager,
                                   LlmUsageLogService llmUsageLogService,
                                   SupplementalAgentRunner supplementalAgentRunner,
                                   DebaterOutputParser debaterOutputParser,
                                   DebatePromptBudgetService debatePromptBudgetService) {
        this.agentFactory = agentFactory;
        this.eventPublisher = eventPublisher;
        this.llmProviderManager = llmProviderManager;
        this.promptTemplateManager = promptTemplateManager;
        this.llmUsageLogService = llmUsageLogService;
        this.supplementalAgentRunner = supplementalAgentRunner;
        this.debaterOutputParser = debaterOutputParser;
        this.debatePromptBudgetService = debatePromptBudgetService;
    }

    @Override
    public void execute(AnalysisContext context, Consumer<AgentMessage> messageConsumer) {
        log.info("debate_strategy_start sessionId={} stockCode={}",
                context.getSessionId(), context.getStockCode());

        // 线程安全包装：确保并行辩手不会同时写入 SSE emitter
        Consumer<AgentMessage> threadSafeConsumer = msg -> {
            synchronized (messageConsumer) {
                messageConsumer.accept(msg);
            }
        };

        // ── Phase 1: 数据采集（复用流水线 Agent）──────────────────
        context.setPhase(AnalysisContext.ExecutionPhase.RESEARCHER_RUNNING);
        executeAgent(AgentRole.RESEARCHER, context, threadSafeConsumer);

        context.setPhase(AnalysisContext.ExecutionPhase.PARALLEL_ANALYSIS_RUNNING);
        executeSupplementalAnalysis(context, threadSafeConsumer);

        if (context.getResearcherCoreThesis() == null) {
            throw new RuntimeException("Phase 1 数据采集失败，无法启动辩论");
        }

        // ── Phase 2: 多模型辩论 ──────────────────────────────────
        context.setPhase(AnalysisContext.ExecutionPhase.DEBATE_RUNNING);

        DebateConfig config = resolveDebateConfig(context);
        List<DebaterSlot> debaters = resolveDebaters(config, context);
        List<DebateRound> rounds = new ArrayList<>();

        // Round 0: 独立立论
        DebateRound round0 = executeDebateRound(
                0, debaters, context, rounds, config, threadSafeConsumer);
        rounds.add(round0);
        context.setDebateHistory(new ArrayList<>(rounds));

        // Round 1..N: 交叉质疑
        for (int r = 1; r <= config.rounds(); r++) {
            DebateRound round = executeDebateRound(
                    r, debaters, context, rounds, config, threadSafeConsumer);
            rounds.add(round);
            context.setDebateHistory(new ArrayList<>(rounds));
        }

        // 降级检查
        checkDegradation(context, debaters, rounds);

        // ── Phase 3: 仲裁（PM 自动检测 debateHistory 切换 JUDGE 模板）──────
        context.setPhase(AnalysisContext.ExecutionPhase.PORTFOLIO_MANAGER_RUNNING);
        executeAgent(AgentRole.PORTFOLIO_MANAGER, context, threadSafeConsumer);

        context.setPhase(AnalysisContext.ExecutionPhase.COMPLETED);
        log.info("debate_strategy_complete sessionId={}", context.getSessionId());
    }

    @Override
    public String getStrategyName() {
        return STRATEGY_NAME;
    }

    // ==================== Phase 1: 复用流水线 Agent ====================

    private void executeAgent(AgentRole role, AnalysisContext context,
                              Consumer<AgentMessage> messageConsumer) {
        context.checkExecutionBudget();
        context.markAgentRunning(role);
        eventPublisher.publishAgentStart(role, context);

        try {
            BaseAgent agent = agentFactory.getAgent(role);
            AgentOutput output = agent.analyze(context, messageConsumer);
            context.addAgentOutput(role, output);

            if (output != null && output.getStatus() == AgentOutput.AgentStatus.COMPLETED) {
                context.markAgentCompleted(role, output);
                eventPublisher.publishAgentComplete(role, output);
            } else {
                String errorMsg = output != null ? output.getErrorMessage() : "Agent output is null";
                context.markAgentFailed(role, errorMsg);
                eventPublisher.publishAgentError(role, new RuntimeException(errorMsg));
            }
        } catch (Exception ex) {
            context.markAgentFailed(role, ex.getMessage());
            eventPublisher.publishAgentError(role, ex);
            log.warn("debate_phase1_agent_failed role={} sessionId={} message={}",
                    role.getCode(), context.getSessionId(), ex.getMessage(), ex);
        }
    }

    void executeSupplementalAnalysis(AnalysisContext context,
                                     Consumer<AgentMessage> messageConsumer) {
        AgentRole[] supplementalRoles = {AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST};

        supplementalAgentRunner.run(
                "debate",
                context,
                List.of(supplementalRoles),
                role -> executeAgent(role, context, messageConsumer));
    }

    // ==================== Phase 2: 多模型辩论 ====================

    private DebateRound executeDebateRound(
            int roundNumber,
            List<DebaterSlot> debaters,
            AnalysisContext context,
            List<DebateRound> previousRounds,
            DebateConfig config,
            Consumer<AgentMessage> threadSafeConsumer) {

        context.checkExecutionBudget();
        log.info("debate_round_start sessionId={} round={}/{}",
                context.getSessionId(), roundNumber, config.rounds());

        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<Callable<DebaterResult>> callables = debaters.stream()
                    .<Callable<DebaterResult>>map(slot -> () -> executeDebater(
                            slot, roundNumber, context, previousRounds, config, threadSafeConsumer))
                    .toList();
            List<Future<DebaterResult>> futures = executor.invokeAll(
                    callables, DEBATE_ROUND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            List<DebaterTask> tasks = new ArrayList<>();
            for (int index = 0; index < debaters.size(); index++) {
                tasks.add(new DebaterTask(debaters.get(index), futures.get(index)));
            }
            if (tasks.stream().anyMatch(task -> task.future().isCancelled())) {
                log.warn("debate_round_timeout round={} sessionId={}",
                        roundNumber, context.getSessionId());
            }

            List<DebaterResult> results = tasks.stream()
                    .map(this::resolveDebaterTaskResult)
                    .toList();

            log.info("debate_round_complete sessionId={} round={} success={} failed={}",
                    context.getSessionId(), roundNumber,
                    results.stream().filter(r -> !r.isFailed()).count(),
                    results.stream().filter(DebaterResult::isFailed).count());

            return DebateRound.builder()
                    .roundNumber(roundNumber)
                    .results(results)
                    .build();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("debate_round_interrupted round={} sessionId={}",
                    roundNumber, context.getSessionId(), ex);
            return failedDebateRound(roundNumber, debaters, "辩论轮次被取消");
        } finally {
            executor.shutdownNow();
            awaitDebaterTermination(executor, roundNumber, context);
        }
    }

    private DebateRound failedDebateRound(
            int roundNumber, List<DebaterSlot> debaters, String reason) {
        return DebateRound.builder()
                .roundNumber(roundNumber)
                .results(debaters.stream().map(slot -> failedDebaterResult(slot, reason)).toList())
                .build();
    }

    private void awaitDebaterTermination(
            ExecutorService executor, int roundNumber, AnalysisContext context) {
        try {
            if (!executor.awaitTermination(1, TimeUnit.SECONDS)) {
                log.warn("debate_round_executor_termination_timeout round={} sessionId={}",
                        roundNumber, context.getSessionId());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("debate_round_executor_termination_interrupted round={} sessionId={}",
                    roundNumber, context.getSessionId());
        }
    }

    private DebaterResult resolveDebaterTaskResult(DebaterTask task) {
        Future<DebaterResult> future = task.future();
        if (future.isCancelled()) {
            return failedDebaterResult(task.slot(), "超时或被取消");
        }
        if (!future.isDone()) {
            return failedDebaterResult(task.slot(), "超时或未完成");
        }
        try {
            DebaterResult result = future.get();
            return result != null ? result : failedDebaterResult(task.slot(), "辩手未返回结果");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return failedDebaterResult(task.slot(), "辩手结果获取被取消");
        } catch (ExecutionException ex) {
            return failedDebaterResult(task.slot(), ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage());
        }
    }

    private DebaterResult failedDebaterResult(DebaterSlot slot, String reason) {
        return DebaterResult.builder()
                .debaterId(slot.getId())
                .providerId(slot.getProviderId())
                .providerLabel(slot.getLabel())
                .modelName(resolveModelName(slot))
                .failed(true)
                .failureReason(reason != null ? reason : "辩手执行失败")
                .build();
    }

    private DebaterResult executeDebater(
            DebaterSlot slot,
            int roundNumber,
            AnalysisContext context,
            List<DebateRound> previousRounds,
            DebateConfig config,
            Consumer<AgentMessage> threadSafeConsumer) {

        Consumer<AgentMessage> safe = threadSafeConsumer != null ? threadSafeConsumer : msg -> {};
        AgentRole debaterRole = slot.getRole();
        long startTime = System.currentTimeMillis();
        String sysPrompt = null;
        String userPrompt = null;
        String fullOutput = null;
        String modelName = resolveModelName(slot);

        try {
            safe.accept(AgentMessage.status(debaterRole, AgentOutput.AgentStatus.RUNNING));

            userPrompt = buildDebaterUserPrompt(roundNumber, context);
            sysPrompt = buildDebaterSysPrompt(
                    slot, roundNumber, context, previousRounds, config, userPrompt);

            // 按 providerId 直连 LLM（不走策略级路由）
            DebaterLlmResult llmResult = callDebaterLlmStream(slot, sysPrompt, userPrompt, safe, context);
            fullOutput = llmResult.text();
            long durationMs = System.currentTimeMillis() - startTime;

            String previousStance = previousRounds == null || previousRounds.isEmpty() ? null
                    : previousRounds.getLast().getResults().stream()
                            .filter(result -> slot.getId().equals(result.getDebaterId()) && result.isUsable())
                            .map(DebaterResult::getStance).findFirst().orElse(null);
            ParsedDebaterOutput parsedOutput = roundNumber > 0
                    ? debaterOutputParser.parse(fullOutput, previousStance) : debaterOutputParser.parse(fullOutput);

            safe.accept(AgentMessage.finalAnswer(
                    debaterRole,
                    DebaterOutputPresentation.format(fullOutput, parsedOutput)));
            safe.accept(AgentMessage.status(debaterRole, AgentOutput.AgentStatus.COMPLETED));

            // 将辩手输出存入 agentOutputs 以便历史恢复
            AgentOutput debaterAgentOutput = AgentOutput.success(
                    debaterRole, fullOutput, parsedOutput.coreArgument());
            debaterAgentOutput.setDurationMs(durationMs);
            applyProviderUsage(debaterAgentOutput, llmResult.usage());
            context.addAgentOutput(debaterRole, debaterAgentOutput);

            return DebaterResult.builder()
                    .debaterId(slot.getId())
                    .providerId(slot.getProviderId())
                    .providerLabel(slot.getLabel())
                    .modelName(modelName)
                    .stance(parsedOutput.stance())
                    .confidence(parsedOutput.confidence())
                    .coreArgument(parsedOutput.coreArgument())
                    .fullOutput(fullOutput)
                    .failed(false)
                    .build();

        } catch (Exception ex) {
            log.warn("debater_failed id={} round={} message={}", slot.getId(), roundNumber, ex.getMessage(), ex);
            if (ex instanceof DebaterStreamException interrupted && !interrupted.output.isBlank()) {
                fullOutput = interrupted.output + "\n\n> 本次输出已中断，以上内容未形成完整结论。";
                AgentOutput partial = AgentOutput.failure(debaterRole, ex.getMessage());
                partial.setFullOutput(fullOutput);
                context.addAgentOutput(debaterRole, partial);
                AgentMessage error = AgentMessage.error(debaterRole, ex.getMessage());
                error.setPartialOutput(fullOutput);
                safe.accept(error);
            }
            safe.accept(AgentMessage.status(debaterRole, AgentOutput.AgentStatus.FAILED));
            return DebaterResult.builder()
                    .debaterId(slot.getId())
                    .providerId(slot.getProviderId())
                    .providerLabel(slot.getLabel())
                    .modelName(modelName)
                    .fullOutput(fullOutput)
                    .failed(true)
                    .failureReason(ex.getMessage())
                    .build();
        }
    }

    private String resolveModelName(DebaterSlot slot) {
        return llmProviderManager.getModelNameByProviderId(slot.getProviderId());
    }

    /**
     * 按 providerId 直连 LLM，流式输出。
     * 绕过 BaseAgent / ReActAgent 体系和策略级路由，直接用 LLMProviderManager.getModelByProviderId。
     */
    private DebaterLlmResult callDebaterLlmStream(
            DebaterSlot slot,
            String sysPrompt,
            String userPrompt,
            Consumer<AgentMessage> safeConsumer, AnalysisContext context) {

        var invocation = context.pinModel("direct:" + slot.getProviderId() + ":" + slot.getRole().getCode(), () -> {
            if (context.getFrozenProviderIds() != null) {
                throw new IllegalArgumentException("本次执行开始时未配置该辩论模型: " + slot.getProviderId());
            }
            // Legacy callers without an orchestrator still pin on first resolution.
            synchronized (llmProviderManager) {
                return new com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation(
                        llmProviderManager.getModelByProviderId(slot.getProviderId(), slot.getRole()),
                        slot.getProviderId(), resolveModelName(slot), false,
                        llmProviderManager.getGenerationParameters(slot.getProviderId()));
            }
        });
        Model model = new ObservedAnalysisModel(invocation, context, slot.getRole(),
                LlmUsageRecorderPort.InvocationKind.STOCK_ANALYSIS, llmUsageLogService);

        List<Msg> messages = List.of(
                Msg.builder().role(MsgRole.SYSTEM).textContent(sysPrompt).build(),
                Msg.builder().role(MsgRole.USER).textContent(userPrompt).build()
        );

        StringBuilder output = new StringBuilder();
        StreamMarkdownNormalizer normalizer = new StreamMarkdownNormalizer();
        SingleCallUsageCapture usageCapture = new SingleCallUsageCapture();

        try {
            model.stream(messages, null, null)
                .timeout(Duration.ofSeconds(LLM_STREAM_TIMEOUT_SECONDS))
                .doOnNext(resp -> {
                    usageCapture.capture(resp.getUsage());
                    resp.getContent().forEach(block -> {
                        if (block instanceof TextBlock tb && tb.getText() != null && !tb.getText().isEmpty()) {
                            output.append(tb.getText());
                            safeConsumer.accept(
                                    AgentMessage.streamOutput(slot.getRole(), normalizer, tb.getText()));
                        }
                    });
                })
                .blockLast();
        } catch (RuntimeException exception) {
            throw new DebaterStreamException(output.toString(), exception);
        }

        return new DebaterLlmResult(output.toString(), usageCapture.usage());
    }

    private static final class DebaterStreamException extends RuntimeException {
        private final String output;

        private DebaterStreamException(String output, Throwable cause) {
            super(cause.getMessage(), cause);
            this.output = output;
        }
    }

    private void applyProviderUsage(AgentOutput output, TokenUsage usage) {
        if (output == null || usage == null || !usage.hasTokenCounts()) {
            return;
        }
        output.setInputTokens(value(usage.inputTokens()));
        output.setOutputTokens(value(usage.outputTokens()));
        output.setUsageEstimated(false);
        output.setUsageMethod(LlmUsageRecorderPort.USAGE_METHOD_PROVIDER);
    }

    private static TokenUsage toTokenUsage(ChatUsage usage) {
        if (usage == null) {
            return null;
        }
        int inputTokens = Math.max(usage.getInputTokens(), 0);
        int outputTokens = Math.max(usage.getOutputTokens(), 0);
        if (inputTokens + outputTokens <= 0) {
            return null;
        }
        return new TokenUsage(inputTokens, outputTokens);
    }

    private static int value(Integer value) {
        return value == null ? 0 : value;
    }

    private record DebaterLlmResult(String text, TokenUsage usage) {}

    private record DebaterTask(DebaterSlot slot, Future<DebaterResult> future) {}

    private static class SingleCallUsageCapture {
        private TokenUsage latest;

        void capture(ChatUsage usage) {
            TokenUsage tokenUsage = toTokenUsage(usage);
            if (tokenUsage != null) {
                this.latest = tokenUsage;
            }
        }

        TokenUsage usage() {
            return latest;
        }
    }

    // ==================== Prompt 构建 ====================

    private String buildDebaterSysPrompt(
            DebaterSlot slot,
            int roundNumber,
            AnalysisContext context,
            List<DebateRound> previousRounds,
            DebateConfig config,
            String userPrompt) {
        StringBuilder researchData = new StringBuilder();
        if (context.getResearcherCoreThesis() != null) {
            researchData.append("## 研究员报告\n").append(context.getResearcherCoreThesis()).append("\n\n");
        }
        if (context.getTechnicalCoreThesis() != null) {
            researchData.append("## 技术分析\n").append(context.getTechnicalCoreThesis()).append("\n\n");
        }
        if (context.getSentimentCoreThesis() != null) {
            researchData.append("## 舆情分析\n").append(context.getSentimentCoreThesis()).append("\n\n");
        }

        String memory = context.formatMemoryForPrompt();
        String skillSummary = buildSkillSummary(context);
        StringBuilder opponents = new StringBuilder();
        appendOpponentsSection(opponents, slot, previousRounds);
        String templateKey = roundNumber == 0
                ? PromptTemplateManager.DEBATER_INITIAL
                : PromptTemplateManager.DEBATER_REBUTTAL;
        return debatePromptBudgetService.renderWithinBudget(
                templateKey,
                Map.of(
                        "framework_section", slot.getFramework() != null
                                ? "# 分析框架\n\n" + slot.getFramework() : "",
                        "research_data", researchData.toString(),
                        "memory_section", memory != null ? memory : "",
                        "skill_section", skillSummary != null ? skillSummary : "",
                        "stance_instruction", slot.getStanceHint() != null
                                ? "# 立场指令\n\n" + slot.getStanceHint() : "",
                        "opponents_section", opponents.toString()),
                userPrompt,
                config.maxInputTokensPerDebater(), context);
    }

    private void appendOpponentsSection(StringBuilder sb, DebaterSlot currentSlot,
                                        List<DebateRound> previousRounds) {
        if (previousRounds == null || previousRounds.isEmpty()) {
            return;
        }

        sb.append("# 其他辩手的论点\n\n");
        DebateRound lastRound = previousRounds.getLast();
        for (DebaterResult result : lastRound.getResults()) {
            if (!result.isUsable() || result.getDebaterId().equals(currentSlot.getId())) {
                continue;
            }

            sb.append("## ").append(result.getProviderLabel());
            if (result.getStance() != null) {
                sb.append(" (").append(result.getStance()).append(")");
            }
            sb.append("\n");
            if (result.getCoreArgument() != null) {
                sb.append(result.getCoreArgument()).append("\n\n");
            }
        }
    }

    private String buildDebaterUserPrompt(int roundNumber, AnalysisContext context) {
        String stockDesc = context.getStockDescription();
        String contract = "\n\n" + promptTemplateManager.getPrompt(PromptTemplateManager.DEBATER_OUTPUT_CONTRACT, context);
        String key = roundNumber == 0 ? PromptTemplateManager.DEBATER_INITIAL_TASK : PromptTemplateManager.DEBATER_REBUTTAL_TASK;
        return promptTemplateManager.getPrompt(key, context).replace("{{stock_description}}", stockDesc) + contract;
    }

    // ==================== 配置与工具方法 ====================

    private DebateConfig resolveDebateConfig(AnalysisContext context) {
        DebateConfig config = context.getDebateConfig();
        if (config == null) {
            throw new IllegalArgumentException("辩论配置快照缺失，无法启动辩论");
        }
        return config;
    }

    private List<DebaterSlot> resolveDebaters(DebateConfig config, AnalysisContext context) {
        List<Map<String, Object>> models = config.debaterModels();
        if (models == null || models.size() < MIN_PROVIDERS_FOR_DEBATE) {
            var providers = context.getFrozenProviderIds() != null
                    ? context.getFrozenProviderIds() : new ArrayList<>(llmProviderManager.getAvailableProviders());
            if (providers.size() < MIN_PROVIDERS_FOR_DEBATE) {
                throw new IllegalArgumentException(
                        "辩论模式至少需要 " + MIN_PROVIDERS_FOR_DEBATE + " 个可用的 LLM provider，当前仅有 " + providers.size() + " 个");
            }
            models = new ArrayList<>();
            int count = 0;
            for (String pid : providers) {
                if (count >= MAX_DEBATERS) break;
                models.add(Map.of("providerId", pid, "label", pid));
                count++;
            }
        }
        if (models.size() > MAX_DEBATERS) {
            models = models.subList(0, MAX_DEBATERS);
        }

        List<DebaterSlot> slots = new ArrayList<>();
        for (int i = 0; i < models.size(); i++) {
            Map<String, Object> m = models.get(i);
            String providerId = String.valueOf(m.get("providerId"));
            String label = (String) m.getOrDefault("label", providerId);

            DebaterSlot.DebaterSlotBuilder builder = DebaterSlot.builder()
                    .id("DEBATER_" + (i + 1))
                    .role(DEBATER_ROLES[i])
                    .label(label)
                    .providerId(providerId);

            if ("ADVERSARIAL".equals(config.mode())) {
                builder.stanceHint(promptTemplateManager.getPrompt(ADVERSARIAL_STANCE_KEYS[i], context));
            } else if ("MULTI_PERSPECTIVE".equals(config.mode())) {
                builder.framework(promptTemplateManager.getPrompt(FRAMEWORK_KEYS[i], context));
            }
            slots.add(builder.build());
        }
        return slots;
    }

    private void checkDegradation(AnalysisContext context, List<DebaterSlot> debaters, List<DebateRound> rounds) {
        boolean hasValidResults = rounds.stream()
                .flatMap(r -> r.getResults().stream())
                .anyMatch(DebaterResult::isUsable);

        long failedDebaters = debaters.stream()
                .filter(d -> rounds.stream()
                        .flatMap(r -> r.getResults().stream())
                        .filter(r -> r.getDebaterId().equals(d.getId()))
                        .noneMatch(DebaterResult::isUsable))
                .count();

        if (!hasValidResults) {
            context.setDegradationReason("全部辩手执行失败，已降级为流水线分析模式");
            log.warn("debate_fully_degraded sessionId={}", context.getSessionId());
        } else if (failedDebaters > debaters.size() / 2) {
            context.setDegradationReason(
                    "部分辩手执行失败（" + failedDebaters + "/" + debaters.size() + "），基于有限辩论给出建议");
            log.warn("debate_partial_degradation sessionId={} failed={}/{}",
                    context.getSessionId(), failedDebaters, debaters.size());
        }
    }

    // ==================== 知识技能摘要 ====================

    /** 辩论模式下技能摘要 token 预算（~1500 chars ≈ 1000 tokens） */
    private static final int DEBATE_SKILL_SUMMARY_BUDGET_CHARS = 1500;

    /**
     * 从 context 的 availableSkills 构建受控长度的技能摘要段落。
     * 每个技能仅保留 name + description（不包含 skillContent，避免辩论模式 token 超支）。
     * 返回 null 表示无可用技能。
     */
    private String buildSkillSummary(AnalysisContext context) {
        List<AgentSkill> skills = context.getAvailableSkills();
        if (skills == null || skills.isEmpty()) return null;

        StringBuilder sb = new StringBuilder();
        sb.append("## 投资分析框架参考\n");
        sb.append("以下为可选的投资分析方法论，你可以在分析中参考使用：\n\n");

        int remaining = DEBATE_SKILL_SUMMARY_BUDGET_CHARS - sb.length();
        for (AgentSkill skill : skills) {
            String entry = "- **" + skill.getName() + "**: " + skill.getDescription() + "\n";
            if (remaining - entry.length() < 0) break;
            sb.append(entry);
            remaining -= entry.length();
        }

        return sb.toString();
    }
}
