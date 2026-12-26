package com.agentinvest.analysis;

import com.agentinvest.agent.application.AnalysisExecutionContract;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.analysis.verification.AnalysisVerdictService;
import com.agentinvest.analysis.verification.VerdictContract;
import com.agentinvest.analysis.verification.vo.AnalysisQualityVO;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureReason;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureDiagnosticsVO;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.vo.AnalysisSessionVO;
import com.agentinvest.analysis.vo.AnalysisSessionSummaryVO;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.PageResult;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.notification.event.NotificationEvent;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 分析会话持久化服务
 * 支持幂等性保障，重复提交相同 sessionId 返回已有结果
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisSessionService extends ServiceImpl<AnalysisSessionMapper, AnalysisSessionEntity>
        implements AnalysisSessionDomainService {

    private final ApplicationEventPublisher eventPublisher;
    private final AnalysisVerdictService verdictService;
    private final AnalysisVerdictMapper verdictMapper;
    private final AnalysisVerificationMapper verificationMapper;
    private final Clock clock;

    @Value("${app.analysis.created-timeout-seconds:60}")
    private long createdTimeoutSeconds = 60;

    @Value("${app.analysis.session-cleanup-batch-size:200}")
    private int cleanupBatchSize = 200;

    /**
     * 幂等性创建会话（推荐使用）
     * 如果 sessionId 已存在，返回已有会话而不是重新创建
     *
     * @param context 分析上下文
     * @return 幂等性结果和会话实体
     */
    @Override
    public IdempotentCreateResult getOrCreateSession(AnalysisContext context) {
        String sessionId = context.getSessionId();
        
        // 先检查是否已存在
        AnalysisSessionEntity existing = getById(sessionId);
        if (existing != null) {
            log.info("idempotent_session_found sessionId={} status={}", sessionId, existing.getSessionStatus());
            
            // 如果已完成，返回 COMPLETED 状态，可直接使用结果
            if ("COMPLETED".equals(existing.getSessionStatus())) {
                return new IdempotentCreateResult(IdempotentResult.COMPLETED, existing);
            }
            // 如果正在运行或已创建，返回 EXISTING 状态
            return new IdempotentCreateResult(IdempotentResult.EXISTING, existing);
        }
        
        // 不存在则创建新会话
        AnalysisSessionEntity entity = AnalysisSessionEntity.builder()
                .id(sessionId)
                .userId(context.getUserId())
                .stockCode(context.getStockCode())
                .stockName(context.getStockName())
                .strategyId(context.getStrategyId())
                .userQuery(context.getUserQuery())
                .sessionStatus("CREATED")
                .analysisMode(resolveAnalysisMode(context))
                .outputs(new HashMap<>())
                .debateHistory(List.of())
                .toolEvidence(List.of())
                .createdAt(LocalDateTime.now(clock))
                .build();
        
        boolean saved = save(entity);
        if (!saved) {
            // 可能是并发插入，再次查询
            existing = getById(sessionId);
            if (existing != null) {
                log.info("concurrent_session_detected sessionId={}", sessionId);
                return new IdempotentCreateResult(IdempotentResult.EXISTING, existing);
            }
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "创建分析会话失败");
        }
        
        log.info("analysis_session_created sessionId={} userId={} stockCode={}",
                entity.getId(), entity.getUserId(), entity.getStockCode());
        return new IdempotentCreateResult(IdempotentResult.CREATED, entity);
    }

    /**
     * 创建会话（保留旧方法，建议使用 getOrCreateSession）
     */
    @Override
    public void createSession(AnalysisContext context) {
        AnalysisSessionEntity entity = AnalysisSessionEntity.builder()
                .id(context.getSessionId())
                .userId(context.getUserId())
                .stockCode(context.getStockCode())
                .stockName(context.getStockName())
                .strategyId(context.getStrategyId())
                .userQuery(context.getUserQuery())
                .sessionStatus("CREATED")
                .analysisMode(resolveAnalysisMode(context))
                .outputs(new HashMap<>())
                .debateHistory(List.of())
                .toolEvidence(List.of())
                .createdAt(LocalDateTime.now(clock))
                .build();
        boolean saved = save(entity);
        if (!saved) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "创建分析会话失败");
        }
        log.info("analysis_session_persisted sessionId={} userId={} stockCode={}",
                entity.getId(), entity.getUserId(), entity.getStockCode());
    }

    @Override
    @Transactional
    public boolean markRunning(String sessionId) {
        LocalDateTime now = LocalDateTime.now(clock);
        return update(new LambdaUpdateWrapper<AnalysisSessionEntity>()
                .eq(AnalysisSessionEntity::getId, sessionId)
                .eq(AnalysisSessionEntity::getSessionStatus, "CREATED")
                .gt(AnalysisSessionEntity::getCreatedAt, now.minusSeconds(createdTimeoutSeconds))
                .set(AnalysisSessionEntity::getSessionStatus, "RUNNING")
                .set(AnalysisSessionEntity::getStartedAt, now));
    }

    @Override
    @Transactional
    public boolean markCompleted(AnalysisContext context) {
        return updateSessionOutputs(context, "COMPLETED", buildOutputs(context), LocalDateTime.now(clock));
    }

    @Override
    @Transactional
    public boolean markFailed(AnalysisContext context, String errorMessage) {
        Map<String, Object> outputs = buildOutputs(context);
        outputs.put("errorMessage", errorMessage);
        if (context.getFailureCode() != null) {
            outputs.put("failureCode", context.getFailureCode());
        }
        return updateSessionOutputs(context, "FAILED", outputs, LocalDateTime.now(clock));
    }

    @Override
    @Transactional
    public boolean markCancelled(AnalysisContext context) {
        Map<String, Object> outputs = buildOutputs(context);
        outputs.put("phase", "CANCELLED");
        return updateSessionOutputs(context, "CANCELLED", outputs, LocalDateTime.now(clock));
    }

    @Override
    public List<String> expireCreatedSessions() {
        LocalDateTime now = LocalDateTime.now(clock);
        return baseMapper.expireCreatedSessions(now.minusSeconds(createdTimeoutSeconds), now, cleanupBatchSize);
    }

    @Override
    public List<String> expireRunningSessions() {
        LocalDateTime now = LocalDateTime.now(clock);
        // 正常执行预算最多 1h，排队最多 1h；3h 是崩溃/挂死兜底，不是业务超时。
        return baseMapper.expireRunningSessions(now.minusHours(3), now, cleanupBatchSize);
    }

    @Override
    public boolean afterCompleted(AnalysisContext context) {
        boolean memoryEligible = false;
        if (AnalysisExecutionContract.requiresDecision(context)) {
            try {
                memoryEligible = verdictService.captureVerdict(context);
            } catch (Exception e) {
                log.warn("verdict_capture_failed sessionId={} error={}", context.getSessionId(), e.getMessage());
            }
        }
        publishNotificationEvent(context, "COMPLETED", extractSummary(context));
        return memoryEligible;
    }

    @Override
    public void afterFailed(AnalysisContext context, String errorMessage) {
        publishNotificationEvent(context, "FAILED", errorMessage);
    }

    private void publishNotificationEvent(AnalysisContext context, String status, String summary) {
        log.info("notification_publishing sessionId={} userId={} status={}", context.getSessionId(), context.getUserId(), status);
        try {
            eventPublisher.publishEvent(new NotificationEvent(
                    context.getUserId(),
                    context.getSessionId(),
                    context.getStockCode(),
                    context.getStockName(),
                    status,
                    summary,
                    context.getUserQuery(),
                    LocalDateTime.now(clock)
            ));
        } catch (Exception e) {
            log.warn("notification_publish_failed sessionId={} error={}", context.getSessionId(), e.getMessage());
        }
    }

    private String extractSummary(AnalysisContext context) {
        Map<AgentRole, AgentOutput> agentOutputs = context.getAgentOutputs();
        if (agentOutputs.isEmpty()) {
            return "分析已完成，请查看详情";
        }
        // 优先取 PM 的核心论点
        AgentOutput pmOutput = agentOutputs.get(AgentRole.PORTFOLIO_MANAGER);
        if (pmOutput != null && pmOutput.getCoreThesis() != null && !pmOutput.getCoreThesis().isBlank()) {
            return truncateThesis(pmOutput.getCoreThesis());
        }
        // 单分析师模式：取第一个有内容的分析师输出
        for (AgentOutput output : agentOutputs.values()) {
            if (output != null && output.getCoreThesis() != null && !output.getCoreThesis().isBlank()) {
                return truncateThesis(output.getCoreThesis());
            }
        }
        return "分析已完成，请查看详情";
    }

    private String truncateThesis(String thesis) {
        return thesis.length() > 200 ? thesis.substring(0, 200) + "..." : thesis;
    }

    private Map<String, Object> buildOutputs(AnalysisContext context) {
        Map<String, Object> outputs = new HashMap<>();
        outputs.put("executionSnapshot", context.getExecutionAudit().snapshot(context));
        outputs.put("phase", context.getPhase() != null ? context.getPhase().name() : null);
        outputs.put("coreTheses", context.getCoreTheses());
        outputs.put("agentOutputs", context.getAgentOutputs());
        outputs.put("debateHistory", context.getDebateHistory());
        outputs.put("traceId", context.getTraceId());
        outputs.put("requestedRoles", context.getTargetRoles() == null ? List.of() : context.getTargetRoles());
        if (context.getExecutionBudget() != null) {
            outputs.put("executionBudget", context.getExecutionBudget().snapshot());
        }
        return outputs;
    }

    private boolean updateSessionOutputs(
            AnalysisContext context,
            String sessionStatus,
            Map<String, Object> outputs,
            LocalDateTime completedAt
    ) {
        AnalysisSessionEntity updateEntity = new AnalysisSessionEntity();
        updateEntity.setSessionStatus(sessionStatus);
        updateEntity.setCompletedAt(completedAt);
        updateEntity.setOutputs(outputs == null ? new HashMap<>() : outputs);
        updateEntity.setAnalysisMode(resolveAnalysisMode(context));
        updateEntity.setDebateHistory(resolveDebateHistory(context));
        updateEntity.setToolEvidence(context.getToolEvidenceSnapshots());
        var claim = new LambdaUpdateWrapper<AnalysisSessionEntity>()
                .eq(AnalysisSessionEntity::getId, context.getSessionId());
        if ("CANCELLED".equals(sessionStatus)) {
            claim.eq(AnalysisSessionEntity::getUserId, context.getUserId())
                    .in(AnalysisSessionEntity::getSessionStatus, "CREATED", "RUNNING");
        } else {
            claim.eq(AnalysisSessionEntity::getSessionStatus, "RUNNING");
        }
        return update(updateEntity, claim);
    }

    private String resolveAnalysisMode(AnalysisContext context) {
        return context.getAnalysisMode() == null || context.getAnalysisMode().isBlank()
                ? "PIPELINE" : context.getAnalysisMode();
    }

    private List<DebateRound> resolveDebateHistory(AnalysisContext context) {
        return context.getDebateHistory() == null ? List.of() : context.getDebateHistory();
    }

    @Override
    public PageResult<AnalysisSessionVO> queryHistory(
            Long userId,
            Integer pageNum,
            Integer pageSize,
            String stockCode,
            String sessionStatus,
            LocalDateTime startTime,
            LocalDateTime endTime
    ) {
        Page<AnalysisSessionEntity> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<AnalysisSessionEntity> wrapper = new LambdaQueryWrapper<AnalysisSessionEntity>()
                .eq(AnalysisSessionEntity::getUserId, userId)
                .orderByDesc(AnalysisSessionEntity::getCreatedAt);
        if (stockCode != null && !stockCode.isBlank()) {
            wrapper.like(AnalysisSessionEntity::getStockCode, stockCode);
        }
        if (sessionStatus != null && !sessionStatus.isBlank()) {
            wrapper.eq(AnalysisSessionEntity::getSessionStatus, sessionStatus);
        }
        if (startTime != null) {
            wrapper.ge(AnalysisSessionEntity::getCreatedAt, startTime);
        }
        if (endTime != null) {
            wrapper.le(AnalysisSessionEntity::getCreatedAt, endTime);
        }

        Page<AnalysisSessionEntity> result = page(page, wrapper);

        List<String> sessionIds = result.getRecords().stream()
                .map(AnalysisSessionEntity::getId).toList();
        Map<String, AnalysisVerdictEntity> verdictMap = batchLoadVerdicts(sessionIds);
        Map<String, AnalysisVerificationEntity> verificationMap = batchLoadVerifications(verdictMap.values().stream()
                .filter(v -> VerdictContract.hasExplicitStance(v.getExtractionStatus(), v.getStance()))
                .map(AnalysisVerdictEntity::getSessionId).toList());

        return PageResult.of(
                pageNum,
                pageSize,
                result.getTotal(),
                result.getRecords().stream()
                        .map(e -> toVO(e, verdictMap.get(e.getId()), verificationMap.get(e.getId())))
                        .toList()
        );
    }

    @Override
    public List<AnalysisSessionSummaryVO> queryRecentSummaries(Long userId, int limit) {
        return baseMapper.selectRecentSummaries(userId, Math.clamp(limit, 1, 10));
    }

    private Map<String, AnalysisVerdictEntity> batchLoadVerdicts(List<String> sessionIds) {
        if (sessionIds.isEmpty()) return Map.of();
        return verdictMapper.selectList(
                        new LambdaQueryWrapper<AnalysisVerdictEntity>()
                                .in(AnalysisVerdictEntity::getSessionId, sessionIds))
                .stream().collect(Collectors.toMap(AnalysisVerdictEntity::getSessionId, v -> v, (a, b) -> a));
    }

    private Map<String, AnalysisVerificationEntity> batchLoadVerifications(List<String> sessionIds) {
        if (sessionIds.isEmpty()) return Map.of();
        return verificationMapper.selectList(
                        new LambdaQueryWrapper<AnalysisVerificationEntity>()
                                .in(AnalysisVerificationEntity::getSessionId, sessionIds))
                .stream().collect(Collectors.toMap(AnalysisVerificationEntity::getSessionId, v -> v, (a, b) -> a));
    }

    private AnalysisSessionVO toVO(AnalysisSessionEntity entity, AnalysisVerdictEntity verdict, AnalysisVerificationEntity verification) {
        AnalysisSessionVO.AnalysisSessionVOBuilder builder = AnalysisSessionVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .stockCode(entity.getStockCode())
                .stockName(entity.getStockName())
                .strategyId(entity.getStrategyId())
                .userQuery(entity.getUserQuery())
                .sessionStatus(entity.getSessionStatus())
                .analysisMode(entity.getAnalysisMode())
                .outputs(entity.getOutputs())
                .debateHistory(entity.getDebateHistory())
                .startedAt(entity.getStartedAt())
                .completedAt(entity.getCompletedAt())
                .createdAt(entity.getCreatedAt());

        if (verdict != null) {
            var qualityCheck = AnalysisQualityVO.fromSnapshot(verdict.getDataSnapshot());
            AnalysisSessionVO.VerificationSummary summary = AnalysisSessionVO.VerificationSummary.builder()
                    .qualityCheck(qualityCheck)
                    .referenceQuote(referenceQuote(verdict, qualityCheck))
                    .stance(verdict.getStance())
                    .action(verdict.getAction())
                    .confidence(verdict.getConfidence())
                    .horizonDays(verdict.getHorizonDays())
                    .entryPrice(verdict.getEntryPrice())
                    .extractionStatus(verdict.getExtractionStatus())
                    .extractionError(verdict.getExtractionError())
                    .verificationStatus(verification != null ? verification.getStatus() : null)
                    .failureReason(verification != null
                            ? AnalysisVerificationFailureReason.from(verification.getErrorMessage()) : null)
                    .failureDiagnostics(verification != null
                            ? AnalysisVerificationFailureDiagnosticsVO.fromDetail(
                                    verification.getErrorMessage(), verification.getDetail())
                            : null)
                    .returnPct(verification != null ? verification.getReturnPct() : null)
                    .benchmarkReturnPct(verification != null ? verification.getBenchmarkReturnPct() : null)
                    .excessReturnPct(verification != null ? verification.getExcessReturnPct() : null)
                    .returnComparison(verification != null
                            ? com.agentinvest.analysis.verification.vo.AnalysisReturnComparisonVO.fromDetail(
                                    verification.getDetail(), verification.getStatus()) : null)
                    .directionHit(verification != null ? verification.getDirectionHit() : null)
                    .score(verification != null ? verification.getScore() : null)
                    .build();
            builder.verificationSummary(summary);
        }

        return builder.build();
    }

    private AnalysisSessionVO.ReferenceQuote referenceQuote(AnalysisVerdictEntity verdict, AnalysisQualityVO quality) {
        var snapshot = verdict.getDataSnapshot();
        var entryPrice = verdict.getEntryPrice();
        // 迁移可能改过参考价。仅在当前价格与核验用的冻结价格一致时关联旧证据。
        if (snapshot == null || entryPrice == null || quality.checks().stream().noneMatch(check ->
                "entryPrice".equals(check.field()) && "frozen-reference".equals(check.evidenceId())
                        && check.evidenceValue() != null && entryPrice.compareTo(check.evidenceValue()) == 0)) {
            return null;
        }
        String source = snapshotText(snapshot, "quoteSource");
        Object basis = snapshot.get("referencePriceBasis");
        if ("TOOL_QUOTE".equals(basis) && "toolEvidence".equals(source)) {
            return new AnalysisSessionVO.ReferenceQuote(source, null, snapshotText(snapshot, "quoteCapturedAt"),
                    snapshotText(snapshot, "quoteEvidenceId"));
        }
        if ("LIVE_QUOTE".equals(basis) && !"toolEvidence".equals(source)) {
            return new AnalysisSessionVO.ReferenceQuote(source, snapshotText(snapshot, "quoteTime"), null, null);
        }
        return null;
    }

    private String snapshotText(Map<String, Object> snapshot, String key) {
        return snapshot.get(key) instanceof String value && !value.isBlank() ? value : null;
    }

    @Override
    public AnalysisSessionEntity getBySessionIdAndUser(String sessionId, Long userId) {
        return getOne(new LambdaQueryWrapper<AnalysisSessionEntity>()
                .eq(AnalysisSessionEntity::getId, sessionId)
                .eq(AnalysisSessionEntity::getUserId, userId)
                .last("LIMIT 1"));
    }

    @Override
    @Transactional
    public Integer deleteByUserIdAndStockCode(Long userId, String stockCode) {
        if (userId == null || stockCode == null || stockCode.isBlank()) {
            return 0;
        }
        String normalizedStockCode = stockCode.trim().toLowerCase();
        LambdaQueryWrapper<AnalysisSessionEntity> wrapper = new LambdaQueryWrapper<AnalysisSessionEntity>()
                .select(AnalysisSessionEntity::getId)
                .eq(AnalysisSessionEntity::getUserId, userId)
                .apply("LOWER(stock_code) = {0}", normalizedStockCode)
                .in(AnalysisSessionEntity::getSessionStatus, AnalysisResumeService.TERMINAL)
                .orderByAsc(AnalysisSessionEntity::getId)
                .last("FOR UPDATE");
        List<String> sessionIds = list(wrapper).stream()
                .map(AnalysisSessionEntity::getId)
                .collect(Collectors.toList());
        if (sessionIds.isEmpty()) {
            return 0;
        }
        deleteDependentsBySessionIds(sessionIds);
        boolean removed = removeByIds(sessionIds);
        if (!removed) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "删除分析历史失败");
        }
        return sessionIds.size();
    }

    @Override
    @Transactional
    public void deleteBySessionIdAndUserId(String sessionId, Long userId) {
        LambdaQueryWrapper<AnalysisSessionEntity> wrapper = new LambdaQueryWrapper<AnalysisSessionEntity>()
                .select(AnalysisSessionEntity::getId, AnalysisSessionEntity::getSessionStatus)
                .eq(AnalysisSessionEntity::getId, sessionId)
                .eq(AnalysisSessionEntity::getUserId, userId);
        AnalysisSessionEntity session = getOne(wrapper.last("FOR UPDATE"));
        if (session == null) {
            throw new BusinessException(ResultCode.ANALYSIS_NOT_FOUND, "会话不存在或无权限");
        }
        if (!AnalysisResumeService.TERMINAL.contains(session.getSessionStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "分析仍在进行，请先取消后再删除");
        }
        deleteDependentsBySessionIds(List.of(sessionId));
        removeById(sessionId);
    }

    private void deleteDependentsBySessionIds(List<String> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        verificationMapper.delete(new LambdaQueryWrapper<AnalysisVerificationEntity>()
                .in(AnalysisVerificationEntity::getSessionId, sessionIds));
        verdictMapper.delete(new LambdaQueryWrapper<AnalysisVerdictEntity>()
                .in(AnalysisVerdictEntity::getSessionId, sessionIds));
    }
}
