package com.agentinvest.agent.infrastructure.persistence;

import com.agentinvest.agent.application.MemoryConfigService;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.MemoryConfig;
import com.agentinvest.agent.infrastructure.persistence.mapper.MemoryDataMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 记忆系统（V1: pg_trgm）
 * 支持编程式事务管理，保障数据一致性
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryService {

    private static final Integer EMBEDDING_DIM = 1536;

    private final MemoryDataMapper memoryDataMapper;
    private final MemoryConfigService memoryConfigService;
    private final PlatformTransactionManager transactionManager;

    @Value("${app.memory.pgvector-enabled:false}")
    private Boolean pgvectorEnabled;

    private volatile Boolean embeddingColumnAvailable;
    private TransactionTemplate transactionTemplate;

    @PostConstruct
    public void init() {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
    }

    public void enrichContext(AnalysisContext context) {
        context.setRecalledFacts(List.of());
        context.setHistorySummary(null);
        try {
            Long userId = context.getUserId();
            if (userId == null) {
                log.debug("memory_recall_skipped stockCode={} reason=no_user", context.getStockCode());
                return;
            }
            MemoryConfig config = memoryConfigService.getConfig(userId);
            if (!Boolean.TRUE.equals(config.getEnabled())) {
                return;
            }
            int promptFactLimit = AnalysisContext.clampMemoryPromptLimit(
                    config.getMaxKeyFacts(), AnalysisContext.MEMORY_PROMPT_MAX_FACTS);
            int promptSummaryLimit = AnalysisContext.clampMemoryPromptLimit(
                    config.getSummaryMaxLength(), AnalysisContext.MEMORY_PROMPT_MAX_SUMMARY_LENGTH);

            List<String> facts = recallKeyFacts(userId, context.getStockCode(), context.getUserQuery(), promptFactLimit);
            if (Boolean.TRUE.equals(pgvectorEnabled) && hasEmbeddingColumn()) {
                List<String> semanticFacts = recallSemanticKeyFacts(
                        userId, context.getStockCode(), context.getUserQuery(), promptFactLimit);
                Set<String> merged = new LinkedHashSet<>(facts);
                merged.addAll(semanticFacts);
                context.setRecalledFacts(limitFacts(new ArrayList<>(merged), promptFactLimit));
            } else {
                context.setRecalledFacts(limitFacts(facts, promptFactLimit));
            }
            context.setHistorySummary(AnalysisContext.truncateMemoryText(
                    loadSummary(userId, context.getStockCode()), promptSummaryLimit));
            int factsCount = context.getRecalledFacts() != null ? context.getRecalledFacts().size() : 0;
            boolean hasSummary = context.getHistorySummary() != null && !context.getHistorySummary().isBlank();
            log.info("memory_enriched userId={} stockCode={} factsCount={} hasSummary={}",
                    userId, context.getStockCode(), factsCount, hasSummary);
        } catch (RuntimeException ex) {
            context.setRecalledFacts(List.of());
            context.setHistorySummary(null);
            context.getExecutionAudit().incomplete("MEMORY_RECALL_FAILED");
            log.warn("memory_recall_failed userId={} stockCode={} message={}",
                    context.getUserId(), context.getStockCode(), ex.getMessage(), ex);
        }
    }

    /**
     * 持久化分析上下文到记忆系统
     * 使用编程式事务管理，保障数据一致性
     * 部分写入失败时完整回滚
     */
    public void persistContext(AnalysisContext context) {
        try {
            Long userId = context.getUserId();
            if (userId == null) {
                log.debug("memory_persist_skipped sessionId={} stockCode={} reason=no_user",
                        context.getSessionId(), context.getStockCode());
                return;
            }
            MemoryConfig config = memoryConfigService.getConfig(userId);
            if (!Boolean.TRUE.equals(config.getEnabled())) {
                return;
            }
            
            // 验证 Agent 输出完整性
            OutputValidationResult validation = validateAgentOutputs(context);
            if (!validation.isValid()) {
                log.warn("memory_persist_validation_failed sessionId={} issues={}", 
                        context.getSessionId(), validation.issues());
                return;
            }
            
            // 使用编程式事务确保原子性
            transactionTemplate.executeWithoutResult(status -> {
                try {
                    // 防止其他调用入口跳过应用层准入，来源必须是已完成、已提交的核验观点。
                    if (!memoryDataMapper.isEligibleDecisionSource(userId, context.getStockCode(), context.getSessionId())) {
                        return;
                    }
                    saveRecentRounds(userId, context, config.getRecentRoundsKeep());
                    saveKeyFact(userId, context, config.getMaxKeyFacts());
                    upsertSummary(userId, context, config.getSummaryMaxLength());
                    log.info("memory_persist_success userId={} sessionId={} stockCode={}",
                            userId, context.getSessionId(), context.getStockCode());
                } catch (RuntimeException ex) {
                    status.setRollbackOnly();
                    throw ex;
                }
            });
        } catch (RuntimeException ex) {
            log.warn("memory_persist_failed sessionId={} message={}", context.getSessionId(), ex.getMessage(), ex);
        }
    }

    /**
     * 验证 Agent 输出完整性
     */
    private OutputValidationResult validateAgentOutputs(AnalysisContext context) {
        List<String> issues = new ArrayList<>();
        
        Map<AgentRole, AgentOutput> outputs = context.getAgentOutputs();
        if (outputs == null || outputs.isEmpty()) {
            issues.add("No agent outputs available");
            return new OutputValidationResult(false, issues);
        }
        
        // 检查关键 Agent 输出
        AgentOutput portfolioOutput = outputs.get(AgentRole.PORTFOLIO_MANAGER);
        if (portfolioOutput == null) {
            issues.add("Missing PORTFOLIO_MANAGER output");
        } else {
            if (portfolioOutput.getStatus() != AgentOutput.AgentStatus.COMPLETED) {
                issues.add("PORTFOLIO_MANAGER output is not completed");
            }
            if (portfolioOutput.getCoreThesis() == null || portfolioOutput.getCoreThesis().isBlank()) {
                issues.add("PORTFOLIO_MANAGER coreThesis is empty");
            }
            if (portfolioOutput.getFullOutput() == null || portfolioOutput.getFullOutput().isBlank()) {
                issues.add("PORTFOLIO_MANAGER fullOutput is empty");
            }
        }
        
        // 检查输出内容长度
        for (Map.Entry<AgentRole, AgentOutput> entry : outputs.entrySet()) {
            AgentOutput output = entry.getValue();
            if (output != null && output.getFullOutput() != null && output.getFullOutput().length() > 50000) {
                issues.add(entry.getKey().getCode() + " output exceeds 50K chars");
            }
        }
        
        return new OutputValidationResult(issues.isEmpty(), issues);
    }

    /**
     * 输出验证结果
     */
    private record OutputValidationResult(boolean isValid, List<String> issues) {}

    private List<String> recallKeyFacts(Long userId, String stockCode, String userQuery, Integer limit) {
        // 传空字符串触发 SQL 的 query='' 分支，返回全部事实按时间排序
        // 不使用 userQuery 做 similarity 过滤，避免 pg_trgm 阈值过高导致全部被过滤
        return memoryDataMapper.recallKeyFacts(userId, stockCode, "", limit);
    }

    private List<String> recallSemanticKeyFacts(Long userId, String stockCode, String userQuery, Integer limit) {
        if (userQuery == null || userQuery.isBlank()) {
            return new ArrayList<>();
        }
        String embeddingLiteral = toPgVectorLiteral(buildPseudoEmbedding(userQuery));
        return memoryDataMapper.recallSemanticKeyFacts(userId, stockCode, embeddingLiteral, limit);
    }

    private String loadSummary(Long userId, String stockCode) {
        List<String> list = memoryDataMapper.loadSummary(userId, stockCode);
        return list.isEmpty() ? null : list.getFirst();
    }

    private List<String> limitFacts(List<String> facts, int limit) {
        if (facts == null || facts.size() <= limit) {
            return facts;
        }
        return new ArrayList<>(facts.subList(0, limit));
    }

    private void saveRecentRounds(Long userId, AnalysisContext context, Integer keepRounds) {
        int round = 1;
        for (Map.Entry<AgentRole, AgentOutput> entry : context.getAgentOutputs().entrySet()) {
            AgentOutput output = entry.getValue();
            if (output == null) {
                continue;
            }
            memoryDataMapper.insertRecentRound(
                    userId,
                    context.getStockCode(),
                    round++,
                    context.getSessionId(),
                    entry.getKey().getCode(),
                    output.getCoreThesis(),
                    output.getFullOutput(),
                    LocalDateTime.now()
            );
        }
        Integer keep = keepRounds == null ? 4 : Math.max(1, keepRounds);
        memoryDataMapper.cleanupRecentRounds(userId, context.getStockCode(), keep);
    }

    private void saveKeyFact(Long userId, AnalysisContext context, Integer maxKeyFacts) {
        AgentOutput portfolioOutput = context.getAgentOutputs().get(AgentRole.PORTFOLIO_MANAGER);
        if (portfolioOutput == null || portfolioOutput.getCoreThesis() == null || portfolioOutput.getCoreThesis().isBlank()) {
            return;
        }
        if (Boolean.TRUE.equals(pgvectorEnabled) && hasEmbeddingColumn()) {
            String embeddingLiteral = toPgVectorLiteral(buildPseudoEmbedding(portfolioOutput.getCoreThesis()));
            memoryDataMapper.insertKeyFactWithEmbedding(
                    userId,
                    context.getStockCode(),
                    portfolioOutput.getCoreThesis(),
                    "DECISION",
                    AgentRole.PORTFOLIO_MANAGER.getCode(),
                    context.getSessionId(),
                    0.8,
                    embeddingLiteral,
                    LocalDateTime.now()
            );
        } else {
            memoryDataMapper.insertKeyFact(
                    userId,
                    context.getStockCode(),
                    portfolioOutput.getCoreThesis(),
                    "DECISION",
                    AgentRole.PORTFOLIO_MANAGER.getCode(),
                    context.getSessionId(),
                    0.8,
                    LocalDateTime.now()
            );
        }
        Integer keep = maxKeyFacts == null ? 20 : Math.max(5, maxKeyFacts);
        memoryDataMapper.cleanupKeyFacts(userId, context.getStockCode(), keep);
    }

    private void upsertSummary(Long userId, AnalysisContext context, Integer summaryMaxLength) {
        AgentOutput portfolioOutput = context.getAgentOutputs().get(AgentRole.PORTFOLIO_MANAGER);
        if (portfolioOutput == null || portfolioOutput.getFullOutput() == null || portfolioOutput.getFullOutput().isBlank()) {
            return;
        }

        // 只缓存可追溯的观点摘录；注入时仍实时重建，不信任旧 memory.summary。
        String summary = loadSummary(userId, context.getStockCode());
        if (summary == null) {
            summary = "";
        }
        int maxLength = summaryMaxLength == null ? 300 : Math.max(100, summaryMaxLength);
        if (summary.length() > maxLength) {
            summary = summary.substring(0, maxLength);
        }

        Integer keyFactsCount = memoryDataMapper.countKeyFacts(userId, context.getStockCode());
        Integer roundsCount = memoryDataMapper.countRecentRounds(userId, context.getStockCode());

        memoryDataMapper.upsertMemory(
                userId,
                context.getStockCode(),
                summary,
                keyFactsCount == null ? 0 : keyFactsCount,
                roundsCount == null ? 0 : roundsCount,
                LocalDateTime.now()
        );
    }

    private boolean hasEmbeddingColumn() {
        if (embeddingColumnAvailable != null) {
            return embeddingColumnAvailable;
        }
        try {
            Integer count = memoryDataMapper.countEmbeddingColumn();
            embeddingColumnAvailable = count != null && count > 0;
        } catch (RuntimeException ex) {
            embeddingColumnAvailable = false;
            log.warn("memory_embedding_column_probe_failed message={}", ex.getMessage(), ex);
        }
        return embeddingColumnAvailable;
    }

    /**
     * 教学占位实现，不是真实语义 embedding。字符级 bag-of-buckets，语义分辨能力≈0。
     * 仅在 app.memory.pgvector-enabled=true 时启用（默认关闭）。
     * 接入真实 embedding 模型前不要用于生产场景。
     */
    private float[] buildPseudoEmbedding(String text) {
        float[] vector = new float[EMBEDDING_DIM];
        if (text == null || text.isBlank()) {
            return vector;
        }
        for (int i = 0; i < text.length(); i++) {
            int bucket = Math.abs((text.charAt(i) * 31 + i) % EMBEDDING_DIM);
            vector[bucket] += 1.0f;
        }
        float norm = 0.0f;
        for (float value : vector) {
            norm += value * value;
        }
        norm = (float) Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < vector.length; i++) {
                vector[i] = vector[i] / norm;
            }
        }
        return vector;
    }

    private String toPgVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(vector[i]);
        }
        sb.append("]");
        return sb.toString();
    }
}
