package com.agentinvest.agent.core.model;

import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.common.util.SensitiveTextSanitizer;
import com.stock.crawler.model.GubaPost;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.ResearchReport;
import com.stock.crawler.model.StockQuote;
import com.stock.crawler.model.TechnicalIndicators;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

import io.agentscope.core.skill.AgentSkill;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillSnapshot;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 分析上下文
 * 贯穿整个分析流程
 */
@Data
@Builder
public class AnalysisContext {

    @Builder.Default
    @com.fasterxml.jackson.annotation.JsonIgnore
    private ExecutionAudit executionAudit = new ExecutionAudit();

    @Builder.Default
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Map<String, com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation> pinnedModels = new ConcurrentHashMap<>();

    @com.fasterxml.jackson.annotation.JsonIgnore
    private List<String> frozenProviderIds;

    public com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation pinModel(String key,
            java.util.function.Supplier<com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation> resolver) {
        return pinnedModels.computeIfAbsent(key, ignored -> resolver.get());
    }

    // ==================== 基本信息 ====================

    /**
     * 会话 ID
     */
    private String sessionId;

    /**
     * 追踪 ID（用于日志追踪）
     */
    private String traceId;

    /** 应用层终止原因码，失败时保存到 outputs；不替代用户可读的错误说明。 */
    private String failureCode;

    /** 本次执行显式共享的预算，跨线程仍传递同一对象；不持久化运行对象。 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private AnalysisExecutionBudget executionBudget;

    public void checkExecutionBudget() {
        if (executionBudget != null) executionBudget.check();
    }

    /**
     * 股票代码
     */
    private String stockCode;

    /**
     * 股票名称
     */
    private String stockName;

    /**
     * 用户 ID
     */
    private Long userId;

    /**
     * 策略 ID
     */
    private Long strategyId;

    /**
     * 用户查询
     */
    private String userQuery;

    /**
     * 分析模式（PIPELINE / DEBATE）
     */
    @Builder.Default
    private String analysisMode = "PIPELINE";

    /**
     * 定向执行的 Agent 角色编码（可选）
     */
    @Builder.Default
    private List<String> targetRoles = new ArrayList<>();

    // ==================== 行情数据 ====================

    /**
     * 实时行情
     */
    private StockQuote quote;

    /**
     * K线数据
     */
    private List<KLineData> klineData;

    /**
     * 技术指标
     */
    private TechnicalIndicators indicators;

    /**
     * 财务数据（JSON）
     */
    private String financialData;

    /**
     * 持仓成本价（来自自选股）
     */
    private BigDecimal costPrice;

    /**
     * 持仓数量（来自自选股）
     */
    private Long volume;

    /**
     * 浮盈比例（%），基于成本价和当前价计算
     */
    private BigDecimal unrealizedPnlPercent;

    /**
     * 数据采样时间（用于时效性判断）
     */
    private String dataAsOf;

    /**
     * 研究信息快照（新闻/研报摘要原始载荷）
     */
    private String researcherDataSnapshot;

    /**
     * 研究信息时效性摘要
     */
    private String researcherFreshnessSummary;

    /**
     * 研究数据时效等级（HIGH/MEDIUM/LOW/UNKNOWN）
     */
    private String researchFreshnessLevel;

    /**
     * 是否允许给出“强烈看多/强烈看空”结论
     */
    @Builder.Default
    private Boolean strongRecommendationAllowed = Boolean.TRUE;

    /**
     * 置信度降级原因
     */
    private String confidencePenaltyReason;

    // ==================== 舆情数据 ====================

    /**
     * 研报列表
     */
    private List<ResearchReport> researchReports;

    /**
     * 股吧精选帖子（已过滤高阅读量）
     */
    private List<GubaPost> gubaPosts;

    /**
     * 舆情摘要（研报 + 股吧格式化后的文本）
     */
    private String sentimentSummary;

    /**
     * 策略级 MCP 服务 ID 列表（全角色生效，作为默认值）
     */
    @Builder.Default
    private List<Long> mcpServerIds = new ArrayList<>();

    /**
     * 按 Agent 角色绑定的 MCP 服务 ID 列表
     * key = AgentRole.code（如 "RESEARCHER"），value = serverId 列表
     * 若包含当前角色，则覆盖 {@link #mcpServerIds}
     */
    @Builder.Default
    private Map<String, List<Long>> roleMcpServerIds = new HashMap<>();

    /**
     * 资讯搜索 Provider：BOCHA / TAVILY / DEEPSEEK / AUTO。
     * Tool 签名保持不变，由搜索服务根据该字段路由。
     */
    @Builder.Default
    private String searchProvider = "BOCHA";

    /**
     * 舆情数据状态（READY/PENDING/UNAVAILABLE）
     */
    @Builder.Default
    private String sentimentDataStatus = "PENDING";

    // ==================== Agent 输出 ====================

    /**
     * 各 Agent 的输出（角色 -> 输出）
     */
    @Builder.Default
    private volatile Map<AgentRole, AgentOutput> agentOutputs = new ConcurrentHashMap<>();

    /**
     * 各 Agent 的核心论点（角色 -> 核心论点）
     */
    @Builder.Default
    private volatile Map<AgentRole, String> coreTheses = new ConcurrentHashMap<>();

    /**
     * 执行轨迹（角色 -> 状态轨迹）
     */
    @Builder.Default
    private volatile Map<AgentRole, ExecutionTraceNode> executionTrace = new ConcurrentHashMap<>();

    /** 已取消角色不得由迟到任务重新启动；普通失败仍允许显式重试。 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @lombok.Getter(lombok.AccessLevel.NONE)
    @lombok.EqualsAndHashCode.Exclude
    @lombok.ToString.Exclude
    private final Set<AgentRole> timedOutRoles = EnumSet.noneOf(AgentRole.class);

    /** 工具调用证据快照；对敏感字段脱敏并限制单条及总数量。 */
    @Builder.Default
    private List<ToolEvidenceSnapshot> toolEvidenceSnapshots = new ArrayList<>();

    /** 对外返回独立快照；写入统一经过 setter 或角色生命周期方法。 */
    public synchronized Map<AgentRole, AgentOutput> getAgentOutputs() {
        return copyAgentOutputs(agentOutputs);
    }

    public synchronized void setAgentOutputs(Map<AgentRole, AgentOutput> outputs) {
        agentOutputs = copyAgentOutputs(outputs);
    }

    private static Map<AgentRole, AgentOutput> copyAgentOutputs(Map<AgentRole, AgentOutput> outputs) {
        Map<AgentRole, AgentOutput> copy = new ConcurrentHashMap<>();
        if (outputs != null) outputs.forEach((role, output) -> copy.put(role, output.toBuilder().build()));
        return copy;
    }

    public synchronized Map<AgentRole, String> getCoreTheses() {
        return coreTheses == null ? new ConcurrentHashMap<>() : new ConcurrentHashMap<>(coreTheses);
    }

    public synchronized void setCoreTheses(Map<AgentRole, String> theses) {
        coreTheses = theses == null ? new ConcurrentHashMap<>() : new ConcurrentHashMap<>(theses);
    }

    public synchronized void setExecutionTrace(Map<AgentRole, ExecutionTraceNode> trace) {
        executionTrace = copyExecutionTrace(trace);
    }

    public synchronized Map<AgentRole, ExecutionTraceNode> getExecutionTrace() {
        return copyExecutionTrace(executionTrace);
    }

    private static Map<AgentRole, ExecutionTraceNode> copyExecutionTrace(Map<AgentRole, ExecutionTraceNode> trace) {
        Map<AgentRole, ExecutionTraceNode> copy = new ConcurrentHashMap<>();
        if (trace != null) trace.forEach((role, node) -> copy.put(role, node.toBuilder().build()));
        return copy;
    }

    /** 在同一把锁下复制元素，避免读到工具调用更新到一半的证据。 */
    public synchronized List<ToolEvidenceSnapshot> getToolEvidenceSnapshots() {
        return copyToolEvidence(toolEvidenceSnapshots);
    }

    public synchronized void setToolEvidenceSnapshots(List<ToolEvidenceSnapshot> snapshots) {
        toolEvidenceSnapshots = new ArrayList<>(copyToolEvidence(snapshots));
    }

    private static List<ToolEvidenceSnapshot> copyToolEvidence(List<ToolEvidenceSnapshot> snapshots) {
        return snapshots == null ? List.of() : snapshots.stream()
                .map(snapshot -> snapshot.toBuilder().build()).toList();
    }

    public static final int MAX_TOOL_EVIDENCE_ITEMS = 80;
    public static final int TOOL_EVIDENCE_INPUT_MAX_LENGTH = 2_048;
    public static final int TOOL_EVIDENCE_OUTPUT_MAX_LENGTH = 8_192;

    // ==================== Skill System ====================

    /** 策略关联的知识技能列表（由 AgentOrchestrator 在执行前加载） */
    private List<AgentSkill> availableSkills;

    /** 本次分析使用的知识技能快照元数据（用于完成后持久化溯源） */
    private List<SkillSnapshot> availableSkillSnapshots;

    /** 技能使用审计记录（agent 模块执行期间在内存中积累，完成后统一持久化） */
    @Builder.Default
    private List<SkillKnowledgePort.SkillUsageAuditRecord> skillUsageAudits = new CopyOnWriteArrayList<>();

    // ==================== 记忆系统 ====================

    /**
     * 召回的关键事实
     */
    private List<String> recalledFacts;

    /**
     * 历史摘要
     */
    private String historySummary;

    public static final int MEMORY_PROMPT_MAX_FACTS = 20;
    public static final int MEMORY_PROMPT_MAX_FACT_LENGTH = 150;
    public static final int MEMORY_PROMPT_MAX_SUMMARY_LENGTH = 1000;

    /**
     * 添加技能使用审计记录（线程安全，CopyOnWriteArrayList）
     */
    public void addSkillUsageAudit(SkillKnowledgePort.SkillUsageAuditRecord record) {
        if (skillUsageAudits == null) {
            skillUsageAudits = new CopyOnWriteArrayList<>();
        }
        skillUsageAudits.add(record);
    }

    public synchronized void startToolEvidence(AgentRole role, String toolCallId, String toolName) {
        if (role == null || toolCallId == null || toolCallId.isBlank()) {
            return;
        }
        // Builder 也可能传入不可变集合或调用方持有的元素；写入前复制有界证据列表。
        setToolEvidenceSnapshots(toolEvidenceSnapshots);
        ToolEvidenceSnapshot existing = findToolEvidence(role, toolCallId);
        if (existing != null) {
            return;
        }
        if (toolEvidenceSnapshots.size() >= MAX_TOOL_EVIDENCE_ITEMS) {
            executionAudit.incomplete("TOOL_EVIDENCE_LIMIT");
            return;
        }
        toolEvidenceSnapshots.add(ToolEvidenceSnapshot.builder()
                .toolCallId(toolCallId)
                .roleCode(role.getCode())
                .toolName(toolName)
                .status("RUNNING")
                .inputTruncated(Boolean.FALSE)
                .outputTruncated(Boolean.FALSE)
                .startedAt(LocalDateTime.now())
                .build());
    }

    public synchronized void recordToolEvidenceInput(
            AgentRole role,
            String toolCallId,
            String toolName,
            String input) {
        startToolEvidence(role, toolCallId, toolName);
        ToolEvidenceSnapshot evidence = findToolEvidence(role, toolCallId);
        if (evidence == null) {
            return;
        }
        SensitiveTextSanitizer.SanitizedText sanitized =
                SensitiveTextSanitizer.sanitize(input, TOOL_EVIDENCE_INPUT_MAX_LENGTH);
        evidence.setToolName(toolName);
        evidence.setInput(sanitized.text());
        evidence.setInputHash(sanitized.sha256());
        evidence.setInputTruncated(sanitized.truncated());
    }

    public synchronized void completeToolEvidence(
            AgentRole role,
            String toolCallId,
            String toolName,
            String output,
            boolean succeeded) {
        startToolEvidence(role, toolCallId, toolName);
        ToolEvidenceSnapshot evidence = findToolEvidence(role, toolCallId);
        if (evidence == null) {
            return;
        }
        SensitiveTextSanitizer.SanitizedText sanitized =
                SensitiveTextSanitizer.sanitize(output, TOOL_EVIDENCE_OUTPUT_MAX_LENGTH);
        evidence.setToolName(toolName);
        evidence.setOutput(sanitized.text());
        evidence.setOutputHash(sanitized.sha256());
        evidence.setOutputTruncated(sanitized.truncated());
        evidence.setStatus(succeeded ? "SUCCESS" : "FAILED");
        evidence.setCompletedAt(LocalDateTime.now());
        if (evidence.getStartedAt() == null) {
            evidence.setStartedAt(evidence.getCompletedAt());
        }
        evidence.setDurationMs(Math.max(0L, java.time.Duration.between(
                evidence.getStartedAt(), evidence.getCompletedAt()).toMillis()));
    }

    private ToolEvidenceSnapshot findToolEvidence(AgentRole role, String toolCallId) {
        if (role == null || toolCallId == null || toolEvidenceSnapshots == null) {
            return null;
        }
        String roleCode = role.getCode();
        return toolEvidenceSnapshots.stream()
                .filter(item -> toolCallId.equals(item.getToolCallId()))
                .filter(item -> roleCode.equals(item.getRoleCode()))
                .findFirst()
                .orElse(null);
    }

    /**
     * 更新匹配的审计记录（按 roleCode + agentSkillId 匹配，直接修改可变对象）
     */
    public void updateSkillUsageAudit(String roleCode, String agentSkillId,
                                       java.util.function.Consumer<SkillKnowledgePort.SkillUsageAuditRecord> updater) {
        if (skillUsageAudits == null) return;
        for (SkillKnowledgePort.SkillUsageAuditRecord r : skillUsageAudits) {
            if (roleCode.equals(r.getRoleCode()) && agentSkillId != null
                    && agentSkillId.equals(r.getAgentSkillId())) {
                updater.accept(r);
                return;
            }
        }
    }

    /**
     * 将召回的记忆格式化为受控长度的 Markdown 段落，用于注入 Agent 系统提示词。
     * 使用后端安全上限，避免上下文溢出。
     *
     * @return 格式化的记忆文本，无记忆时返回 null
     */
    public String formatMemoryForPrompt() {
        boolean hasSummary = historySummary != null && !historySummary.isBlank();
        boolean hasFacts = recalledFacts != null && !recalledFacts.isEmpty();
        if (!hasSummary && !hasFacts) return null;

        StringBuilder sb = new StringBuilder();
        sb.append("\n\n## 历史分析记忆（").append(stockCode).append("）\n\n");

        if (hasSummary) {
            String s = truncateMemoryText(historySummary, MEMORY_PROMPT_MAX_SUMMARY_LENGTH);
            sb.append("### 历史观点摘录\n").append(s).append("\n\n");
        }

        if (hasFacts) {
            sb.append("### 历史模型观点\n");
            int limit = Math.min(recalledFacts.size(), MEMORY_PROMPT_MAX_FACTS);
            for (int i = 0; i < limit; i++) {
                String fact = recalledFacts.get(i);
                if (fact != null && !fact.isBlank()) {
                    fact = truncateMemoryText(fact, MEMORY_PROMPT_MAX_FACT_LENGTH);
                    sb.append("- ").append(fact).append("\n");
                }
            }
            sb.append("\n");
        }

        sb.append("> 以上是历史模型观点。MATCHED 仅表示已声明字段与当时证据一致，不代表观点、预测或投资决策正确；使用前须结合当前证据重新判断。\n");

        String result = sb.toString();
        logMemoryInjection(result);
        return result;
    }

    public static int clampMemoryPromptLimit(Integer value, int safetyMax) {
        if (value == null || value <= 0) {
            return safetyMax;
        }
        return Math.min(value, safetyMax);
    }

    public static String truncateMemoryText(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        if (maxLength <= 3) {
            return text.substring(0, Math.max(maxLength, 0));
        }
        return text.substring(0, maxLength - 3) + "...";
    }

    private static final org.slf4j.Logger MEMORY_LOG =
            org.slf4j.LoggerFactory.getLogger(AnalysisContext.class);

    private void logMemoryInjection(String memoryText) {
        MEMORY_LOG.info("memory_injected_into_prompt stockCode={} chars={}",
                stockCode, memoryText.length());
    }

    // ==================== 执行状态 ====================

    /**
     * 当前执行阶段
     */
    @Builder.Default
    private volatile ExecutionPhase phase = ExecutionPhase.INITIALIZED;

    /**
     * 创建时间
     */
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    // ==================== 辩论模式 ====================

    /**
     * 已解析的辩论配置快照。创建会话时确定，执行阶段不再重新选择 Provider。
     */
    private DebateConfig debateConfig;

    /**
     * 辩论历史（Phase 2 产出，供 PM/Judge 读取）
     */
    @Builder.Default
    private List<DebateRound> debateHistory = new ArrayList<>();

    /**
     * 降级原因（辩手大面积失败时设置）
     */
    private String degradationReason;

    /**
     * 执行阶段
     */
    public enum ExecutionPhase {
        INITIALIZED,
        PREPARING_DATA,
        RESEARCHER_RUNNING,
        PARALLEL_ANALYSIS_RUNNING,
        DEBATE_RUNNING,
        PORTFOLIO_MANAGER_RUNNING,
        COMPLETED,
        FAILED
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    @lombok.Getter(lombok.AccessLevel.NONE)
    @lombok.Setter(lombok.AccessLevel.NONE)
    @lombok.EqualsAndHashCode.Exclude
    @lombok.ToString.Exclude
    private ExecutionAudit.Scope phaseTiming;

    public synchronized ExecutionPhase getPhase() {
        return phase;
    }

    public synchronized void setPhase(ExecutionPhase next) {
        if (phaseTiming != null) phaseTiming.close();
        phase = next;
        phaseTiming = next == ExecutionPhase.COMPLETED || next == ExecutionPhase.FAILED
                ? null : executionAudit.stage("phase." + next.name());
    }

    // ==================== 便捷方法 ====================

    /**
     * 添加 Agent 输出
     */
    public synchronized void addAgentOutput(AgentRole role, AgentOutput output) {
        if (timedOutRoles.contains(role)) return;
        ExecutionTraceNode trace = executionTrace == null ? null : executionTrace.get(role);
        if (trace != null && "FAILED".equals(trace.getStatus())) {
            return;
        }
        if (!(agentOutputs instanceof ConcurrentHashMap<?, ?>)) {
            setAgentOutputs(agentOutputs);
        }
        agentOutputs.put(role, output.toBuilder().build());
        if (output.getCoreThesis() != null) {
            if (!(coreTheses instanceof ConcurrentHashMap<?, ?>)) {
                setCoreTheses(coreTheses);
            }
            coreTheses.put(role, output.getCoreThesis());
        }
    }

    public synchronized void markAgentRunning(AgentRole role) {
        if (timedOutRoles.contains(role)) return;
        if (!(executionTrace instanceof ConcurrentHashMap<?, ?>)) {
            setExecutionTrace(executionTrace);
        }
        executionTrace.put(role, ExecutionTraceNode.builder()
                .status("RUNNING")
                .startedAt(LocalDateTime.now())
                .build());
    }

    public synchronized void markAgentCompleted(AgentRole role, AgentOutput output) {
        if (timedOutRoles.contains(role)) return;
        if (!(executionTrace instanceof ConcurrentHashMap<?, ?>)) {
            setExecutionTrace(executionTrace);
        }
        executionTrace.compute(role, (_, node) -> {
            ExecutionTraceNode target = node == null ? new ExecutionTraceNode() : node.toBuilder().build();
            if ("FAILED".equals(target.getStatus())) {
                return target;
            }
            target.setStatus("COMPLETED");
            if (target.getStartedAt() == null) {
                target.setStartedAt(LocalDateTime.now());
            }
            target.setEndedAt(LocalDateTime.now());
            target.setDurationMs(output != null ? output.getDurationMs() : null);
            return target;
        });
    }

    public synchronized void markAgentFailed(AgentRole role, String errorMessage) {
        if (!(executionTrace instanceof ConcurrentHashMap<?, ?>)) {
            setExecutionTrace(executionTrace);
        }
        executionTrace.compute(role, (_, node) -> failedNode(node, errorMessage));
    }

    /** Marks a cancelled Agent as terminal and removes any late partial output. */
    public synchronized void markAgentTimedOut(AgentRole role, String errorMessage) {
        timedOutRoles.add(role);
        if (!(executionTrace instanceof ConcurrentHashMap<?, ?>)) {
            setExecutionTrace(executionTrace);
        }
        executionTrace.compute(role, (_, node) -> failedNode(node, errorMessage));
        if (!(agentOutputs instanceof ConcurrentHashMap<?, ?>)) setAgentOutputs(agentOutputs);
        if (!(coreTheses instanceof ConcurrentHashMap<?, ?>)) setCoreTheses(coreTheses);
        agentOutputs.remove(role);
        coreTheses.remove(role);
    }

    private ExecutionTraceNode failedNode(ExecutionTraceNode node, String errorMessage) {
        ExecutionTraceNode target = node == null ? new ExecutionTraceNode() : node.toBuilder().build();
        target.setStatus("FAILED");
        if (target.getStartedAt() == null) {
            target.setStartedAt(LocalDateTime.now());
        }
        target.setEndedAt(LocalDateTime.now());
        target.setErrorMessage(errorMessage);
        if (target.getStartedAt() != null) {
            target.setDurationMs(java.time.Duration.between(target.getStartedAt(), target.getEndedAt()).toMillis());
        }
        return target;
    }

    /**
     * 返回缺失有效结论或执行失败的研究角色。
     */
    public synchronized List<String> missingResearchRoles() {
        return java.util.stream.Stream.of(AgentRole.RESEARCHER, AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST)
                .filter(role -> coreTheses == null || coreTheses.get(role) == null || coreTheses.get(role).isBlank()
                        || (executionTrace != null && executionTrace.get(role) != null
                            && "FAILED".equals(executionTrace.get(role).getStatus())))
                .map(AgentRole::getCode).toList();
    }

    public synchronized String getResearcherCoreThesis() {
        return coreTheses != null ? coreTheses.get(AgentRole.RESEARCHER) : null;
    }

    /**
     * 获取技术分析师的核心论点
     */
    public synchronized String getTechnicalCoreThesis() {
        return coreTheses != null ? coreTheses.get(AgentRole.TECHNICAL_ANALYST) : null;
    }

    /**
     * 获取舆情分析师的核心论点
     */
    public synchronized String getSentimentCoreThesis() {
        return coreTheses != null ? coreTheses.get(AgentRole.SENTIMENT_ANALYST) : null;
    }

    /**
     * 获取当前价格
     */
    public String getCurrentPrice() {
        return quote != null ? quote.getPrice().toString() : "未知";
    }

    /**
     * 获取股票描述（名称+代码），用于 prompt 和日志
     */
    public String getStockDescription() {
        return stockName != null
                ? stockName + "（" + stockCode + "）"
                : stockCode;
    }

    @Data
    @Builder(toBuilder = true)
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExecutionTraceNode implements Serializable {
        private String status;
        private LocalDateTime startedAt;
        private LocalDateTime endedAt;
        private Long durationMs;
        private String errorMessage;
    }
}
