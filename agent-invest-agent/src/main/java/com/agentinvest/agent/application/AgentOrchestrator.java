package com.agentinvest.agent.application;

import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillLoadResult;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillUsageAuditRecord;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.strategy.ExecutionStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Agent 编排引擎（重构版）
 *
 * 应用设计模式：
 * - 策略模式：通过 ExecutionStrategyRegistry 选择执行策略
 * - 工厂模式：通过 AgentFactory 获取 Agent 实例
 * - 观察者模式：通过 ExecutionEventPublisher 发布事件
 * - 责任链模式：数据准备通过 DataPrepareChain 处理（由策略内部调用）
 *
 * 职责：
 * - 会话管理
 * - 策略选择和委托
 * - 事件发布
 * - 会话清理
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentOrchestrator {

    // 使用策略注册表替代直接依赖具体Agent
    private final ExecutionStrategyRegistry strategyRegistry;
    // 使用事件发布器发布执行事件
    private final ExecutionEventPublisher eventPublisher;
    // 记忆服务用于持久化上下文
    private final MemoryStorePort memoryStorePort;
    // 知识技能加载（可选，无策略关联时跳过）
    private final SkillKnowledgePort skillKnowledgePort;

    @org.springframework.beans.factory.annotation.Autowired
    private com.agentinvest.agent.application.prompt.PromptTemplateManager executionPrompts;

    @org.springframework.beans.factory.annotation.Autowired
    private com.agentinvest.agent.core.port.LlmProviderPort executionModels;

    private final Map<String, AnalysisSession> sessions = new ConcurrentHashMap<>();

    @Value("${app.analysis.session-retention-minutes:30}")
    private long sessionRetentionMinutes;

    @Value("${app.analysis.replay.max-events:2048}")
    private int replayMaxEvents = 2048;
    @Value("${app.analysis.replay.max-characters:2000000}")
    private long replayMaxCharacters = 2_000_000;
    @Value("${app.analysis.replay.retention:15m}")
    private java.time.Duration replayRetention = java.time.Duration.ofMinutes(15);

    /**
     * 执行分析
     *
     * 使用策略模式委托给具体的执行策略
     */
    public void execute(AnalysisSession session) {
        AnalysisContext context = session.getContext();
        context.checkExecutionBudget();

        try (var timing = context.getExecutionAudit().stage("configuration")) {
            if (executionPrompts != null) executionPrompts.freeze(context);
            if (executionModels != null) executionModels.freezeExecutionModels(context);
        }
        // 应用服务已领取 RUNNING；本层只执行，不宣告持久化终态。
        AnalysisExecutionContract.normalizeTargetRoles(context.getAnalysisMode(), context.getTargetRoles());
        // 发布会话开始事件
        eventPublisher.publishSessionStart(session);

        // 使用策略模式选择执行策略
        ExecutionStrategy strategy = strategyRegistry.selectStrategy(context);
        log.info("orchestrator_strategy_selected sessionId={} strategy={}",
                context.getSessionId(), strategy.getStrategyName());

        // 加载策略关联的知识技能（失败不阻塞分析）
        try (var timing = context.getExecutionAudit().stage("skills")) {
            SkillLoadResult skillLoad = skillKnowledgePort.loadSkillKnowledgeForStrategy(context.getStrategyId());
            if (!skillLoad.skills().isEmpty()) {
                context.setAvailableSkills(skillLoad.skills());
                context.setAvailableSkillSnapshots(skillLoad.snapshots());
                for (var skill : skillLoad.skills()) {
                    context.getExecutionAudit().captureText("skill:" + skill.getSkillId(), skill.getSkillContent());
                }
                log.info("orchestrator_skills_loaded sessionId={} skillCount={}",
                        context.getSessionId(), skillLoad.skills().size());
            }
        } catch (Exception ex) {
            context.getExecutionAudit().incomplete("SKILL_LOAD_FAILED");
            log.warn("skill_load_failed sessionId={} message={}",
                    context.getSessionId(), ex.getMessage());
        }

        // 召回历史记忆（失败不阻塞分析）
        try (var timing = context.getExecutionAudit().stage("memory_recall")) {
            memoryStorePort.enrichContext(context);
            context.getExecutionAudit().captureText("memory:injected", context.formatMemoryForPrompt());
        } catch (Exception ex) {
            context.getExecutionAudit().incomplete("MEMORY_RECALL_FAILED");
            log.warn("memory_enrich_failed sessionId={} stockCode={} message={}",
                    context.getSessionId(), context.getStockCode(), ex.getMessage());
        }

        // 委托给策略执行
        context.checkExecutionBudget();
        try (var timing = context.getExecutionAudit().stage("strategy")) {
            strategy.execute(context, session::broadcast);
        }
        context.checkExecutionBudget();

        finalizeSkillUsageAudits(context);

        // 持久化本次分析使用的技能快照（失败不阻塞分析结果）
        try {
            skillKnowledgePort.persistSessionSkillSnapshots(
                    context.getSessionId(), context.getAvailableSkillSnapshots());
        } catch (Exception ex) {
            log.warn("skill_snapshot_persist_failed sessionId={} message={}",
                    context.getSessionId(), ex.getMessage());
        }

        // 持久化技能使用审计记录（失败不阻塞分析结果）
        try {
            List<SkillUsageAuditRecord> audits = context.getSkillUsageAudits();
            if (audits != null && !audits.isEmpty()) {
                skillKnowledgePort.persistSkillUsageAudits(context.getSessionId(), audits);
                log.info("skill_audits_persisted sessionId={} count={}",
                        context.getSessionId(), audits.size());
            }
        } catch (Exception ex) {
            log.warn("skill_audit_persist_failed sessionId={} message={}",
                    context.getSessionId(), ex.getMessage());
        }

        AnalysisExecutionContract.validateResult(context);
        context.checkExecutionBudget();
    }

    /**
     * 创建会话
     */
    public AnalysisSession createSession(AnalysisContext context) {
        AnalysisSession session = new AnalysisSession(context, replayMaxEvents, replayMaxCharacters, replayRetention, java.time.Clock.systemUTC());
        sessions.put(context.getSessionId(), session);
        return session;
    }

    /**
     * 获取会话
     */
    public AnalysisSession getSession(String sessionId) {
        return sessions.get(sessionId);
    }

    /**
     * 订阅会话消息
     */
    public void subscribeToSession(String sessionId, Consumer<AgentMessage> messageConsumer) {
        AnalysisSession session = sessions.get(sessionId);
        if (session != null) {
            session.addSubscriber(messageConsumer);
        }
    }

    /** 执行已经停止但无法持久化终态时释放本机对象，查询端回读数据库状态。 */
    public void removeSession(AnalysisSession session) {
        sessions.remove(session.getSessionId(), session);
    }

    /** 仅在数据库成功过期后调用。启动与过期的所有权由数据库条件更新仲裁。 */
    public void expireCreatedSession(String sessionId) {
        sessions.computeIfPresent(sessionId, (id, session) -> {
            if (session.getStatus() == AnalysisSession.SessionStatus.CREATED) {
                session.fail("未在有效期内建立连接");
                return null;
            }
            return session;
        });
    }

    /**
     * 定时清理已结束的会话，避免内存持续增长
     */
    public void cleanupExpiredSessions() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(sessionRetentionMinutes);
        int before = sessions.size();

        sessions.entrySet().removeIf(entry -> {
            AnalysisSession session = entry.getValue();
            AnalysisSession.LifecycleSnapshot lifecycle = session.getLifecycleSnapshot();
            AnalysisSession.SessionStatus status = lifecycle.status();
            LocalDateTime completedAt = lifecycle.completedAt();

            boolean terminalStatus = AnalysisSession.SessionStatus.COMPLETED.equals(status)
                    || AnalysisSession.SessionStatus.FAILED.equals(status)
                    || AnalysisSession.SessionStatus.CANCELLED.equals(status);
            return terminalStatus && completedAt != null && completedAt.isBefore(threshold);
        });

        int after = sessions.size();
        if (before != after) {
            log.info("cleanup_expired_sessions_done before={} after={} removed={}", before, after, before - after);
        }
    }

    /** 在持久化前根据加载与输出两组证据统一确定缺失原因。 */
    private void finalizeSkillUsageAudits(AnalysisContext context) {
        List<SkillUsageAuditRecord> audits = context.getSkillUsageAudits();
        if (audits == null) return;

        for (SkillUsageAuditRecord audit : audits) {
            audit.setMissingReason(audit.resolveMissingReason());
            if ("SKILL_BOX_NOT_LOADED".equals(audit.getMissingReason())) {
                log.warn("skill_box_not_loaded sessionId={} role={} skill={}",
                        context.getSessionId(), audit.getRoleCode(), audit.getAgentSkillId());
            }
        }
    }
}
