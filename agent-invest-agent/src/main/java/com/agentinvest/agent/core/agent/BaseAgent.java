package com.agentinvest.agent.core.agent;

import com.agentinvest.agent.core.port.LlmProviderPort;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import com.agentinvest.agent.core.port.AgentPromptProviderPort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.skill.InMemoryAgentSkillRepository;
import com.agentinvest.agent.util.AgentConstants;
import com.agentinvest.agent.util.JsonUtils;
import com.agentinvest.agent.util.StreamMarkdownNormalizer;
import com.agentinvest.agent.core.skill.SkillAppliedStepMatcher;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.SkillFilter;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.ConflictPolicy;
import io.agentscope.core.tool.Toolkit;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import reactor.core.Exceptions;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Agent 基类
 * 
 * 应用设计模式：模板方法模式
 * 
 * 优势：
 * 1. 消除子类重复代码
 * 2. 定义统一的执行骨架
 * 3. 通过钩子方法支持子类扩展
 * 
 * 执行流程：
 * 1. 前置处理 preAnalyze()
 * 2. 构建提示词 buildSystemPrompt() / buildUserPrompt()
 * 3. 调用LLM executeLLMCall()
 * 4. 后置处理 postAnalyze()
 */
@Slf4j
@Getter
public abstract class BaseAgent {
    private static final String DEFAULT_ERROR_MESSAGE = "Agent execution failed";

    private static final int ERROR_MESSAGE_UNWRAP_MAX_DEPTH = 8;
    protected static final Duration DEFAULT_MODEL_TIMEOUT = Duration.ofSeconds(120);
    // 首响应前的重试由 LlmResilienceDecorator 统一处理，SDK 不再重启已输出的模型流。
    protected static final int DEFAULT_MODEL_MAX_ATTEMPTS = 1;
    protected static final Duration DEFAULT_TOOL_TIMEOUT = Duration.ofSeconds(30);
    protected static final int DEFAULT_TOOL_MAX_ATTEMPTS = 1;
    private static final String LOAD_SKILL_TOOL = "load_skill_through_path";

    protected final AgentRole role;
    protected final LlmProviderPort llmProviderPort;
    protected final AgentPromptProviderPort promptTemplateManager;
    protected final LlmUsageRecorderPort llmUsageRecorder;
    private final AgentStateStore agentStateStore;

    // 提取 core_thesis 的正则表达式
    private static final Pattern CORE_THESIS_PATTERN = Pattern.compile(
            "<core_thesis>\\s*([\\s\\S]*?)\\s*</core_thesis>",
            Pattern.CASE_INSENSITIVE
    );

    // 降级匹配 "核心论点："
    private static final Pattern CORE_THESIS_FALLBACK_PATTERN = Pattern.compile(
            "核心论点[：:]\\s*([\\s\\S]+?)(?=\\n\\n|$)",
            Pattern.CASE_INSENSITIVE
    );

    protected BaseAgent(
            AgentRole role,
            LlmProviderPort llmProviderPort,
            AgentPromptProviderPort promptTemplateManager,
            LlmUsageRecorderPort llmUsageRecorder,
            AgentStateStore agentStateStore
    ) {
        this.role = role;
        this.llmProviderPort = llmProviderPort;
        this.promptTemplateManager = promptTemplateManager;
        this.llmUsageRecorder = llmUsageRecorder;
        this.agentStateStore = agentStateStore;
    }

    /**
     * 执行分析 - 抽象方法，由子类实现
     * 
     * 为了向后兼容，保留此方法为抽象方法
     * 推荐子类调用 executeWithTemplate() 方法来获得模板方法的好处
     *
     * @param context 分析上下文
     * @param messageConsumer SSE 消息消费者
     * @return Agent 输出
     */
    public abstract AgentOutput analyze(AnalysisContext context, Consumer<AgentMessage> messageConsumer);

    /**
     * 使用模板方法执行分析（推荐）
     * 
     * 应用模板方法模式：定义执行骨架，子类实现钩子方法
     *
     * @param context 分析上下文
     * @param messageConsumer SSE 消息消费者
     * @return Agent 输出
     */
    @Deprecated(forRemoval = true)
    protected AgentOutput executeWithTemplate(AnalysisContext context, Consumer<AgentMessage> messageConsumer) {
        long startTime = System.currentTimeMillis();
        
        try {
            // 1. 前置处理（钩子方法）
            preAnalyze(context);
            
            // 2. 发布运行状态
            messageConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.RUNNING));
            
            // 3. 构建提示词
            String systemPrompt = buildSystemPrompt(context);
            String userPrompt = buildUserPrompt(context);
            
            // 4. 调用LLM（一次解析路由，避免 model 与熔断实例不一致）
            LlmStreamResult llmResult = executeLLMCall(context, systemPrompt, userPrompt, messageConsumer);
            
            // 5. 后置处理（钩子方法）
            AgentOutput output = postAnalyze(context, llmResult.text(), startTime);
            applyProviderUsage(output, llmResult.usage());
            
            // 模型用量已逐调用记录，角色结束不重复计费。
            // 6. 发布完成状态
            messageConsumer.accept(AgentMessage.status(role, AgentOutput.AgentStatus.COMPLETED));
            
            return output;
            
        } catch (Exception ex) {
            return handleAnalysisError(context, ex, startTime, messageConsumer);
        }
    }

    // ==================== 钩子方法（子类可选实现） ====================

    /**
     * 前置处理钩子方法
     * 子类可覆盖以在分析前执行特定逻辑
     */
    protected void preAnalyze(AnalysisContext context) {
        // 默认空实现
    }

    /**
     * 后置处理钩子方法
     * 子类可覆盖以自定义输出处理
     */
    protected AgentOutput postAnalyze(AnalysisContext context, String fullOutput, long startTime) {
        return buildSuccessOutput(fullOutput, startTime);
    }

    /**
     * 错误处理钩子方法
     * 子类可覆盖以自定义错误处理
     */
    protected AgentOutput handleAnalysisError(AnalysisContext context, Exception ex, 
                                               long startTime, Consumer<AgentMessage> messageConsumer) {
        return handleAnalysisError(context, ex, startTime, messageConsumer, routedInvocationFrom(ex));
    }

    protected AgentOutput handleAnalysisError(AnalysisContext context, Exception ex, long startTime,
                                              Consumer<AgentMessage> messageConsumer,
                                              RoutedInvocation routedInvocation) {
        String errorMessage = resolveErrorMessage(ex);
        log.error("agent_analysis_failed role={} stockCode={} message={}", 
                role.getCode(), context.getStockCode(), errorMessage, ex);
        AgentOutput output = buildErrorOutput(errorMessage, startTime);
        String partial = partialOutputFrom(ex);
        if (partial != null && !partial.isBlank()) {
            output.setFullOutput(com.agentinvest.agent.util.MarkdownOutputNormalizer.normalize(partial)
                    + "\n\n> 本次输出已中断，以上内容未形成完整结论。");
        }
        AgentMessage error = AgentMessage.error(role, errorMessage);
        error.setPartialOutput(output.getFullOutput());
        messageConsumer.accept(error);
        return output;
    }

    // ==================== 核心方法（子类可覆盖） ====================

    /**
     * 构建系统提示词
     */
    protected String buildSystemPrompt(AnalysisContext context) {
        return promptTemplateManager.getPrompt(role, context);
    }

    /**
     * 构建用户提示词
     */
    protected String buildUserPrompt(AnalysisContext context) {
        return context.getUserQuery() != null ? context.getUserQuery() : "请分析这只股票";
    }

    protected record LlmStreamResult(String text, String providerId, String modelName, boolean fallbackUsed,
                                     TokenUsage usage) {}

    protected record ReactStreamResult(String text, TokenUsage usage) {}

    /**
     * 执行LLM调用
     * 
     * 模板方法的核心实现，处理LLM调用、流式输出、弹性保护
     */
    @Deprecated(forRemoval = true)
    protected LlmStreamResult executeLLMCall(AnalysisContext context, String systemPrompt, String userPrompt,
                                            Consumer<AgentMessage> messageConsumer) {
        RoutedInvocation inv = context.pinModel(role.getCode(), () -> llmProviderPort.resolveRoutedInvocation(
                context.getStrategyId(), role));

        StringBuilder fullOutput = new StringBuilder();
        SingleCallUsageCapture usageCapture = new SingleCallUsageCapture();

        List<Msg> messages = List.of(
                Msg.builder().role(MsgRole.SYSTEM).textContent(systemPrompt).build(),
                Msg.builder().role(MsgRole.USER).textContent(userPrompt).build()
        );

        try {
            new com.agentinvest.agent.infrastructure.agentscope.ObservedAnalysisModel(inv, context, role,
                    LlmUsageRecorderPort.InvocationKind.STOCK_ANALYSIS, llmUsageRecorder)
                    .stream(messages, null, null)
                    .timeout(Duration.ofSeconds(AgentConstants.LLM_STREAM_TIMEOUT_SECONDS))
                    .doOnNext(resp -> {
                        usageCapture.capture(resp.getUsage());
                        resp.getContent().forEach(block -> {
                            if (block instanceof TextBlock tb
                                    && tb.getText() != null
                                    && !tb.getText().isEmpty()) {
                                fullOutput.append(tb.getText());
                                messageConsumer.accept(AgentMessage.agentOutput(role, tb.getText()));
                            }
                        });
                    })
                    .blockLast();
        } catch (Exception ex) {
            throw new LlmInvocationException(inv, new PartialStreamException(fullOutput.toString(), ex));
        }

        return new LlmStreamResult(
                fullOutput.toString(),
                inv.providerId(),
                inv.modelName(),
                inv.fallbackUsed(),
                usageCapture.usage());
    }

    protected void applyProviderUsage(AgentOutput output, TokenUsage usage) {
        if (output == null || usage == null || !usage.hasTokenCounts()) {
            return;
        }
        output.setInputTokens(value(usage.inputTokens()));
        output.setOutputTokens(value(usage.outputTokens()));
        output.setUsageEstimated(false);
        output.setUsageMethod(LlmUsageRecorderPort.USAGE_METHOD_PROVIDER);
    }

    private String partialOutputFrom(Throwable error) {
        for (int depth = 0; error != null && depth < ERROR_MESSAGE_UNWRAP_MAX_DEPTH; depth++, error = error.getCause()) {
            if (error instanceof PartialStreamException partial) return partial.output;
        }
        return null;
    }

    private static class PartialStreamException extends RuntimeException {
        private final String output;
        private PartialStreamException(String output, Throwable cause) {
            super(cause.getMessage(), cause);
            this.output = output;
        }
    }

    private RoutedInvocation routedInvocationFrom(Exception ex) {
        if (ex instanceof LlmInvocationException invocationException) {
            return invocationException.routedInvocation();
        }
        return null;
    }

    private static class LlmInvocationException extends RuntimeException {
        private final RoutedInvocation routedInvocation;

        private LlmInvocationException(RoutedInvocation routedInvocation, Throwable cause) {
            super(cause);
            this.routedInvocation = routedInvocation;
        }

        private RoutedInvocation routedInvocation() {
            return routedInvocation;
        }
    }

    protected static TokenUsage toTokenUsage(ChatUsage usage) {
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

    private static class TokenUsageAccumulator {
        private int inputTokens;
        private int outputTokens;
        private boolean captured;

        void capture(ChatUsage usage) {
            TokenUsage tokenUsage = toTokenUsage(usage);
            if (tokenUsage == null) {
                return;
            }
            inputTokens += value(tokenUsage.inputTokens());
            outputTokens += value(tokenUsage.outputTokens());
            captured = true;
        }

        TokenUsage usage() {
            if (!captured) {
                return null;
            }
            return new TokenUsage(inputTokens, outputTokens);
        }
    }

    protected ExecutionConfig defaultModelExecutionConfig() {
        return ExecutionConfig.builder()
                .timeout(DEFAULT_MODEL_TIMEOUT)
                .maxAttempts(DEFAULT_MODEL_MAX_ATTEMPTS)
                .build();
    }

    protected ExecutionConfig defaultToolExecutionConfig() {
        return ExecutionConfig.builder()
                .timeout(DEFAULT_TOOL_TIMEOUT)
                .maxAttempts(DEFAULT_TOOL_MAX_ATTEMPTS)
                .build();
    }

    /**
     * 使用 AgentScope v2 事件流执行分析，统一处理 Markdown 规范化和 SSE 事件分发。
     */
    protected String executeReactStream(ReActAgent reactAgent, Msg msg,
                                        Consumer<AgentMessage> safeConsumer, AnalysisContext context) {
        return executeReactStreamWithUsage(reactAgent, msg, safeConsumer, context).text();
    }

    /**
     * 使用 AgentScope v2 事件流执行分析，并累计每次模型调用返回的 provider usage。
     */
    protected ReactStreamResult executeReactStreamWithUsage(ReActAgent reactAgent, Msg msg,
                                                            Consumer<AgentMessage> safeConsumer,
                                                            AnalysisContext context) {
        StreamMarkdownNormalizer normalizer = new StreamMarkdownNormalizer();
        StringBuilder fullOutput = new StringBuilder();
        StringBuilder streamedOutput = new StringBuilder();
        AtomicBoolean resultSeen = new AtomicBoolean(false);
        Map<String, StringBuilder> toolInputBuffers = new LinkedHashMap<>();
        Map<String, StringBuilder> toolResultBuffers = new LinkedHashMap<>();
        TokenUsageAccumulator usageAccumulator = new TokenUsageAccumulator();

        try {
            RuntimeContext runtimeContext = buildRuntimeContext(context);
            reactAgent.streamEvents(List.of(msg), runtimeContext)
                    .doOnNext(event -> handleAgentEvent(
                            event,
                            normalizer,
                            fullOutput,
                            streamedOutput,
                            resultSeen,
                            toolInputBuffers,
                            toolResultBuffers,
                            usageAccumulator,
                            safeConsumer,
                            context))
                    .blockLast();
        } catch (Exception ex) {
            if (resultSeen.get() || streamedOutput.isEmpty()
                    || ex instanceof io.agentscope.core.state.ConcurrentSessionModificationException) throw ex;
            throw new PartialStreamException(streamedOutput.toString(), ex);
        } finally {
            try {
                // ReActAgent is created per analysis. AgentScope 2.0.1 unbinds its shutdown
                // state-saver in close(), preventing the global registry from growing indefinitely.
                reactAgent.close();
            } catch (RuntimeException closeException) {
                log.warn("agentscope_react_agent_close_failed role={} message={}",
                        role, closeException.getMessage(), closeException);
            }
        }
        if (!resultSeen.get() && !streamedOutput.isEmpty()) {
            fullOutput.append(streamedOutput);
        }
        String output = fullOutput.toString();
        logSkillUsageIfMissing(context, output);
        return new ReactStreamResult(output, usageAccumulator.usage());
    }

    private void handleAgentEvent(AgentEvent event,
                                  StreamMarkdownNormalizer normalizer,
                                  StringBuilder fullOutput,
                                  StringBuilder streamedOutput,
                                  AtomicBoolean resultSeen,
                                  Map<String, StringBuilder> toolInputBuffers,
                                  Map<String, StringBuilder> toolResultBuffers,
                                  TokenUsageAccumulator usageAccumulator,
                                  Consumer<AgentMessage> safeConsumer,
                                  AnalysisContext context) {
        if (event instanceof ModelCallEndEvent modelCallEndEvent) {
            usageAccumulator.capture(modelCallEndEvent.getUsage());
            return;
        }
        if (event instanceof TextBlockDeltaEvent textEvent) {
            String delta = textEvent.getDelta();
            if (delta != null && !delta.isBlank()) {
                streamedOutput.append(delta);
                safeConsumer.accept(AgentMessage.streamOutput(role, normalizer, delta));
            }
            return;
        }
        if (event instanceof ThinkingBlockDeltaEvent thinkingEvent) {
            String delta = thinkingEvent.getDelta();
            if (delta != null && !delta.isBlank()) {
                safeConsumer.accept(AgentMessage.reasoning(role, delta));
            }
            return;
        }
        if (event instanceof AgentResultEvent resultEvent) {
            Msg result = resultEvent.getResult();
            String text = result != null ? result.getTextContent() : null;
            if (text != null && !text.isBlank()) {
                resultSeen.set(true);
                fullOutput.append(text);
                safeConsumer.accept(AgentMessage.finalAnswer(role, text));
            }
            return;
        }
        if (event instanceof ToolCallStartEvent toolStart) {
            if (context != null) {
                context.startToolEvidence(role, toolStart.getToolCallId(), toolStart.getToolCallName());
            }
            emitToolCall(toolStart.getToolCallId(), toolStart.getToolCallName(), "calling", null, safeConsumer);
            return;
        }
        if (event instanceof ToolCallDeltaEvent toolDelta) {
            appendBuffer(toolInputBuffers, toolDelta.getToolCallId(), toolDelta.getDelta());
            return;
        }
        if (event instanceof ToolCallEndEvent toolEnd) {
            String input = bufferValue(toolInputBuffers, toolEnd.getToolCallId());
            if (context != null) {
                context.recordToolEvidenceInput(role, toolEnd.getToolCallId(), toolEnd.getToolCallName(), input);
            }
            auditSkillLoadStart(toolEnd.getToolCallName(), toolEnd.getToolCallId(), input, context);
            emitToolCall(toolEnd.getToolCallId(), toolEnd.getToolCallName(), "calling", input, safeConsumer);
            return;
        }
        if (event instanceof ToolResultTextDeltaEvent resultDelta) {
            appendBuffer(toolResultBuffers, resultDelta.getToolCallId(), resultDelta.getDelta());
            return;
        }
        if (event instanceof ToolResultEndEvent resultEnd) {
            String brief = bufferValue(toolResultBuffers, resultEnd.getToolCallId());
            if (context != null) {
                context.completeToolEvidence(
                        role,
                        resultEnd.getToolCallId(),
                        resultEnd.getToolCallName(),
                        brief,
                        resultEnd.getState() == ToolResultState.SUCCESS);
            }
            auditSkillLoadResult(resultEnd.getToolCallName(), resultEnd.getToolCallId(), resultEnd.getState(), context);
            emitToolResult(resultEnd.getToolCallId(), resultEnd.getToolCallName(), brief, resultEnd.getState(), safeConsumer);
        }
    }

    private RuntimeContext buildRuntimeContext(AnalysisContext context) {
        RuntimeContext.Builder builder = RuntimeContext.builder()
                .sessionId(resolveAgentScopeSessionId(context));
        if (context != null && context.getUserId() != null) {
            builder.userId(String.valueOf(context.getUserId()));
        }
        if (context != null) {
            builder.put(AnalysisContext.class, context);
        }
        return builder.build();
    }

    private String resolveAgentScopeSessionId(AnalysisContext context) {
        String roleSuffix = ":" + role.getCode();
        if (context == null) {
            return "anonymous" + roleSuffix;
        }
        if (context.getSessionId() != null && !context.getSessionId().isBlank()) {
            return context.getSessionId() + roleSuffix;
        }
        if (context.getTraceId() != null && !context.getTraceId().isBlank()) {
            return context.getTraceId() + roleSuffix;
        }
        String baseSessionId = context.getStockCode() != null ? context.getStockCode() : "anonymous";
        return baseSessionId + roleSuffix;
    }

    private void appendBuffer(Map<String, StringBuilder> buffers, String key, String delta) {
        if (key == null || delta == null || delta.isEmpty()) {
            return;
        }
        buffers.computeIfAbsent(key, _ -> new StringBuilder()).append(delta);
    }

    private String bufferValue(Map<String, StringBuilder> buffers, String key) {
        StringBuilder buffer = buffers.get(key);
        return buffer != null ? buffer.toString() : null;
    }

    private void emitToolCall(String toolCallId, String toolName, String status, String input,
                              Consumer<AgentMessage> safeConsumer) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", toolCallId);
        data.put("name", toolName);
        data.put("status", status);
        if (input != null && !input.isBlank()) {
            data.put("input", input);
        }
        safeConsumer.accept(AgentMessage.toolCall(role, JsonUtils.toJsonSilently(data)));
    }

    private void emitToolResult(String toolCallId, String toolName, String brief, ToolResultState state,
                                Consumer<AgentMessage> safeConsumer) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", toolCallId);
        data.put("name", toolName);
        data.put("status", state == ToolResultState.SUCCESS ? "done" : "failed");
        if (brief != null && !brief.isBlank()) {
            data.put("brief", brief.length() > 200 ? brief.substring(0, 200) + "..." : brief);
        }
        safeConsumer.accept(AgentMessage.toolCall(role, JsonUtils.toJsonSilently(data)));
    }

    private void auditSkillLoadStart(String toolName, String toolCallId, String input,
                                     AnalysisContext context) {
        if (context == null || !LOAD_SKILL_TOOL.equals(toolName)) {
            return;
        }
        String skillId = extractStringFromToolInput(input, "skillId");
        if (skillId == null) {
            log.warn("skill_audit_load_skill_id_missing role={} input={}", role.getCode(), input);
            return;
        }
        String path = extractStringFromToolInput(input, "path");
        context.updateSkillUsageAudit(role.getCode(), skillId, record -> {
            record.setLoadRequested(true);
            record.setLoadSucceeded(null);
            record.setLoadToolCallId(toolCallId);
            record.setLoadPath(path);
        });
        log.info("skill_audit_load_requested sessionId={} role={} skillId={} toolCallId={}",
                context.getSessionId(), role.getCode(), skillId, toolCallId);
    }

    private void auditSkillLoadResult(String toolName, String toolCallId, ToolResultState state,
                                      AnalysisContext context) {
        if (context == null || !LOAD_SKILL_TOOL.equals(toolName)) {
            return;
        }
        if (context.getSkillUsageAudits() == null) {
            return;
        }
        context.getSkillUsageAudits().stream()
                .filter(record -> role.getCode().equals(record.getRoleCode()))
                .filter(record -> toolCallId != null && toolCallId.equals(record.getLoadToolCallId()))
                .findFirst()
                .ifPresent(record -> {
                    boolean succeeded = state == ToolResultState.SUCCESS;
                    record.setLoadSucceeded(succeeded);
                    log.info("skill_audit_load_completed sessionId={} role={} skillId={} succeeded={}",
                            context.getSessionId(), role.getCode(), record.getAgentSkillId(), succeeded);
                });
    }

    @SuppressWarnings("unchecked")
    private String extractStringFromToolInput(String input, String key) {
        if (input == null || input.isBlank()) {
            return null;
        }
        Map<String, Object> map = JsonUtils.fromJsonSilently(input, Map.class);
        if (map == null) {
            return null;
        }
        Object value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    // ==================== Skill System ====================

    /**
     * 技能注入决策结果
     */
    protected record SkillInjection(AgentSkillRepository skillRepository,
                                    SkillFilter skillFilter,
                                    String enhancedPrompt) {
        public boolean hasSkillRepository() {
            return skillRepository != null;
        }
    }

    /**
     * 统一的技能注入入口：根据技能数量选择策略。
     * - 0 个技能：不做任何处理
     * - 1 个技能：直接将完整 skillContent 注入 system prompt（保底模式）
     * - 多个技能：创建 AgentScope v2 SkillRepository 供动态加载
     *
     * 同时为每个技能创建使用审计记录，写入 AnalysisContext 供执行完成后持久化。
     */
    protected SkillInjection resolveSkillInjection(Toolkit toolkit, String basePrompt,
                                                    AnalysisContext context) {
        if (context == null) {
            return new SkillInjection(null, null, basePrompt);
        }
        List<AgentSkill> allSkills = context.getAvailableSkills();
        if (allSkills == null || allSkills.isEmpty()) {
            return new SkillInjection(null, null, basePrompt);
        }

        List<SkillKnowledgePort.SkillSnapshot> snapshots = context.getAvailableSkillSnapshots();
        List<AgentSkill> skills = filterSkillsForRole(allSkills, snapshots);
        if (skills.isEmpty()) {
            log.debug("skill_filtered_out sessionId={} role={} total={} afterFilter=0",
                    context.getSessionId(), role.getCode(), allSkills.size());
            return new SkillInjection(null, null, basePrompt);
        }

        if (skills.size() == 1) {
            AgentSkill skill = skills.getFirst();
            String injectionMode = "DIRECT_PROMPT";
            String enhanced = basePrompt + "\n\n" + promptTemplateManager.getPrompt("SKILL_SINGLE_USAGE", context) + "\n\n"
                    + "<knowledge_skill name=\"" + skill.getName() + "\">\n"
                    + skill.getSkillContent()
                    + "\n</knowledge_skill>";

            // 记录单 Skill 直注审计
            SkillKnowledgePort.SkillSnapshot snapshot = findSnapshot(snapshots, skill.getSkillId());
            context.addSkillUsageAudit(buildAuditRecord(snapshot, injectionMode, true));
            log.debug("skill_audit_registered sessionId={} role={} skill={} mode={}",
                    context.getSessionId(), role.getCode(), skill.getName(), injectionMode);

            return new SkillInjection(null, null, enhanced);
        }

        // 多 Skill：审计沿用 SKILL_BOX 语义，底层使用 AgentScope v2 repository/dynamic skills。
        String injectionMode = "SKILL_BOX";
        for (AgentSkill skill : skills) {
            SkillKnowledgePort.SkillSnapshot snapshot = findSnapshot(snapshots, skill.getSkillId());
            context.addSkillUsageAudit(buildAuditRecord(snapshot, injectionMode, true));
            log.debug("skill_audit_registered sessionId={} role={} skill={} mode={}",
                    context.getSessionId(), role.getCode(), skill.getName(), injectionMode);
        }
        String enhanced = basePrompt + "\n\n" + promptTemplateManager.getPrompt("SKILL_MULTI_USAGE", context);
        return new SkillInjection(
                new InMemoryAgentSkillRepository(skills),
                SkillFilter.all(),
                enhanced);
    }

    /**
     * 配置 AgentScope v2 runtime 能力：状态存储、权限上下文和动态 SkillRepository。
     */
    protected ReActAgent.Builder configureReactRuntime(ReActAgent.Builder builder,
                                                       SkillInjection skillInjection,
                                                       AnalysisContext context) {
        return configureReactRuntime(builder, skillInjection, context, null);
    }

    protected ReActAgent.Builder configureReactRuntime(ReActAgent.Builder builder,
                                                       SkillInjection skillInjection,
                                                       AnalysisContext context, RoutedInvocation invocation) {
        if (invocation != null) {
            builder.middleware(new com.agentinvest.agent.infrastructure.agentscope.AnalysisUsageMiddleware(
                    context, role, invocation, llmUsageRecorder));
        }
        if (context != null && context.getExecutionBudget() != null) {
            builder.middleware(new com.agentinvest.agent.infrastructure.agentscope.AnalysisBudgetMiddleware(
                    context.getExecutionBudget(), invocation == null));
        }
        builder.stateStore(agentStateStore)
                // 拒绝旧执行者覆盖同一用户、会话和角色的新状态；冲突按角色失败处理。
                .conflictPolicy(ConflictPolicy.FAIL)
                .defaultSessionId(resolveAgentScopeSessionId(context))
                .permissionContext(PermissionContextState.builder()
                        .mode(PermissionMode.DEFAULT)
                        .build())
                .enablePendingToolRecovery(true)
                .skillCodeExecutionEnabled(false);
        if (skillInjection != null && skillInjection.hasSkillRepository()) {
            builder.skillRepository(skillInjection.skillRepository())
                    .skillFilter(skillInjection.skillFilter())
                    .dynamicSkillsEnabled(true);
        }
        return builder;
    }

    /**
     * 按 Skill 的 applicableRoles 过滤：只保留适用于当前 Agent 角色的技能。
     * applicableRoles 为空或 null 时表示全角色可用。
     */
    private List<AgentSkill> filterSkillsForRole(
            List<AgentSkill> skills, List<SkillKnowledgePort.SkillSnapshot> snapshots) {
        if (skills == null || skills.isEmpty()) {
            return List.of();
        }
        Map<String, SkillKnowledgePort.SkillSnapshot> byAgentSkillId = snapshots == null ? Map.of()
                : snapshots.stream().collect(Collectors.toMap(
                SkillKnowledgePort.SkillSnapshot::agentSkillId, Function.identity(), (a, b) -> a));
        String roleCode = this.role.getCode();
        return skills.stream().filter(skill -> {
            SkillKnowledgePort.SkillSnapshot snap = byAgentSkillId.get(skill.getSkillId());
            List<String> roles = snap != null ? snap.applicableRoles() : null;
            return roles == null || roles.isEmpty() || roles.contains(roleCode);
        }).toList();
    }

    /**
     * 从快照列表中查找匹配的 SkillSnapshot
     */
    private SkillKnowledgePort.SkillSnapshot findSnapshot(
            List<SkillKnowledgePort.SkillSnapshot> snapshots, String agentSkillId) {
        if (snapshots == null) {
            return null;
        }
        return snapshots.stream()
                .filter(s -> agentSkillId.equals(s.agentSkillId()))
                .findFirst()
                .orElse(null);
    }

    /**
     * 构建 SkillUsageAuditRecord
     */
    private SkillKnowledgePort.SkillUsageAuditRecord buildAuditRecord(
            SkillKnowledgePort.SkillSnapshot snapshot, String injectionMode, boolean registered) {
        SkillKnowledgePort.SkillUsageAuditRecord record = new SkillKnowledgePort.SkillUsageAuditRecord();
        record.setRoleCode(role.getCode());
        record.setInjectionMode(injectionMode);
        record.setRegistered(registered);
        record.setAppliedSteps(List.of());
        if (snapshot != null) {
            record.setSkillId(snapshot.skillId());
            record.setSkillName(snapshot.skillName());
            record.setSkillVersion(snapshot.skillVersion());
            record.setAgentSkillId(snapshot.agentSkillId());
            record.setSource(snapshot.source());
            record.setPriority(snapshot.priority());
        }
        return record;
    }

    protected void logSkillUsageIfMissing(AnalysisContext context, String fullOutput) {
        if (context == null) {
            return;
        }
        List<AgentSkill> skills = context.getAvailableSkills();
        if (skills == null || skills.isEmpty() || fullOutput == null || fullOutput.isBlank()) {
            return;
        }
        String normalizedOutput = fullOutput.toLowerCase();
        for (AgentSkill skill : skills) {
            String name = skill.getName();
            String description = skill.getDescription();
            boolean nameReferenced = name != null && normalizedOutput.contains(name.toLowerCase());
            boolean descriptionReferenced = description != null
                    && !description.isBlank()
                    && normalizedOutput.contains(description.substring(0, Math.min(12, description.length())).toLowerCase());

            // 更新审计记录中的 referencedInOutput（直接修改可变对象）
            boolean referenced = nameReferenced || descriptionReferenced;

            // 匹配 Skill 中的关键步骤是否在输出中体现
            List<String> appliedSteps = List.of();
            try {
                appliedSteps = SkillAppliedStepMatcher.extractAndMatch(
                        skill.getSkillContent(), fullOutput);
            } catch (Exception e) {
                log.debug("applied_steps_match_failed skill={} error={}", name, e.getMessage());
            }

            // 如果关键步骤被匹配到，也视为技能被引用
            if (!appliedSteps.isEmpty()) {
                referenced = true;
            }

            List<String> finalAppliedSteps = appliedSteps;
            boolean finalReferenced = referenced;
            context.updateSkillUsageAudit(role.getCode(), skill.getSkillId(), r -> {
                r.setReferencedInOutput(finalReferenced);
                r.setAppliedSteps(finalAppliedSteps);
            });

            if (!referenced) {
                log.warn("skill_not_referenced_in_output sessionId={} role={} skillName={}",
                        context.getSessionId(), role.getCode(), name);
            }
            if (!appliedSteps.isEmpty()) {
                log.debug("skill_applied_steps sessionId={} role={} skill={} steps={}",
                        context.getSessionId(), role.getCode(), name, appliedSteps);
            }
        }
    }

    // ==================== 工具方法 ====================

    /**
     * 获取系统提示词模板（兼容旧API）
     */
    protected String getSystemPrompt(AnalysisContext context) {
        return buildSystemPrompt(context);
    }

    /**
     * 获取用户提示词（兼容旧API）
     */
    protected String getUserPrompt(AnalysisContext context) {
        return buildUserPrompt(context);
    }

    protected String withConciseOutputConstraint(String userPrompt) {
        String normalizedPrompt = (userPrompt == null || userPrompt.isBlank()) ? "请分析这只股票" : userPrompt.trim();
        return normalizedPrompt + """

                【输出约束】
                1. 仅输出最关键结论，避免背景铺垫和重复表述；
                2. 正文控制在 5 个要点内，每个要点不超过 2 句话；
                3. 全文建议控制在 300~450 字；
                4. 保留 <core_thesis> 标签并控制在 120 字以内。
                """;
    }

    /**
     * 提取核心论点
     */
    protected String extractCoreThesis(String fullOutput) {
        if (fullOutput == null || fullOutput.isEmpty()) {
            return "";
        }

        // 优先匹配 <core_thesis> 标签
        Matcher matcher = CORE_THESIS_PATTERN.matcher(fullOutput);
        if (matcher.find()) {
            String thesis = matcher.group(1).trim();
            return thesis.length() > 200 ? thesis.substring(0, 200) : thesis;
        }

        // 回退匹配 "核心论点："
        matcher = CORE_THESIS_FALLBACK_PATTERN.matcher(fullOutput);
        if (matcher.find()) {
            log.warn("core_thesis_fallback_used role={} strategy=fallback_label", role.getCode());
            String thesis = matcher.group(1).trim();
            return thesis.length() > 200 ? thesis.substring(0, 200) : thesis;
        }

        // 最终降级为截取最后一段的前200个字符
        log.warn("core_thesis_fallback_used role={} strategy=last_paragraph", role.getCode());
        String[] paragraphs = fullOutput.split("\n\n");
        String lastParagraph = paragraphs[paragraphs.length - 1];
        return lastParagraph.length() > 200 ? lastParagraph.substring(0, 200) : lastParagraph;
    }

    /**
     * 构建成功的 AgentOutput
     */
    protected AgentOutput buildSuccessOutput(String fullOutput, long startTime) {
        String coreThesis = extractCoreThesis(fullOutput);
        String stance = determineStance(fullOutput);

        return AgentOutput.builder()
                .role(role)
                .fullOutput(fullOutput)
                .coreThesis(coreThesis)
                .stance(stance)
                .durationMs(System.currentTimeMillis() - startTime)
                .status(AgentOutput.AgentStatus.COMPLETED)
                .completedAt(LocalDateTime.now())
                .build();
    }

    /**
     * 构建失败的 AgentOutput
     */
    protected AgentOutput buildErrorOutput(String errorMessage, long startTime) {
        return AgentOutput.builder()
                .role(role)
                .errorMessage(errorMessage)
                .durationMs(System.currentTimeMillis() - startTime)
                .status(AgentOutput.AgentStatus.FAILED)
                .completedAt(LocalDateTime.now())
                .build();
    }

    protected String resolveErrorMessage(Throwable throwable) {
        return resolveErrorMessage(throwable, 0);
    }

    private String resolveErrorMessage(Throwable throwable, int depth) {
        if (throwable == null || depth > ERROR_MESSAGE_UNWRAP_MAX_DEPTH) {
            return DEFAULT_ERROR_MESSAGE;
        }
        if (throwable instanceof BusinessException be) {
            String msg = be.getMessage();
            if (msg != null && !msg.isBlank()) {
                return msg;
            }
        }
        if (throwable instanceof LlmInvocationException && throwable.getCause() != null) {
            return resolveErrorMessage(throwable.getCause(), depth + 1);
        }
        if (Exceptions.isRetryExhausted(throwable)) {
            Throwable cause = throwable.getCause();
            if (cause != null) {
                return resolveErrorMessage(cause, depth + 1);
            }
        }
        String raw = throwable.getMessage();
        if (raw != null && raw.contains("getModelName()") && raw.contains("null")) {
            return "未配置可用的 AI 模型，请打开「全局设置 → 模型配置」，添加供应商并填写 API Key 与模型名称。";
        }
        if (raw == null || raw.isBlank()) {
            return DEFAULT_ERROR_MESSAGE;
        }
        return raw;
    }

    /**
     * 判断立场
     */
    protected String determineStance(String output) {
        if (output == null) {
            return "NEUTRAL";
        }

        String lowerOutput = output.toLowerCase();
        long bullishCount = countKeywords(lowerOutput, "看多", "买入", "上涨", "突破", "强势", "bullish", "buy");
        long bearishCount = countKeywords(lowerOutput, "看空", "卖出", "下跌", "跌破", "弱势", "bearish", "sell");

        if (bullishCount > bearishCount * 1.5) {
            return "BULLISH";
        } else if (bearishCount > bullishCount * 1.5) {
            return "BEARISH";
        } else {
            return "NEUTRAL";
        }
    }

    private long countKeywords(String text, String... keywords) {
        long count = 0;
        for (String keyword : keywords) {
            int index = 0;
            while ((index = text.indexOf(keyword.toLowerCase(), index)) != -1) {
                count++;
                index++;
            }
        }
        return count;
    }
}
