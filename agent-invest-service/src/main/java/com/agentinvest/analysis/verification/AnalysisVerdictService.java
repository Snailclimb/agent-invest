package com.agentinvest.analysis.verification;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.analysis.verification.vo.AnalysisQualityVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.GubaPost;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.ResearchReport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisVerdictService {

    private final AnalysisVerdictMapper verdictMapper;
    private final AnalysisVerificationMapper verificationMapper;
    private final AnalysisQualityEvaluator qualityEvaluator;
    private final AnalysisVerdictExtractor extractor;
    private final JudgeDecisionExtractor judgeDecisionExtractor;
    private final TransactionTemplate transactionTemplate;

    /** 返回本次已提交观点是否允许进入决策记忆；已有观点不触发自动补写。 */
    public boolean captureVerdict(AnalysisContext context) {
        String sessionId = context.getSessionId();

        if (verdictExists(sessionId)) {
            log.debug("verdict_already_exists sessionId={}", sessionId);
            return false;
        }

        AgentOutput pmOutput = context.getAgentOutputs().get(AgentRole.PORTFOLIO_MANAGER);

        String fullOutput = pmOutput != null ? pmOutput.getFullOutput() : null;
        String fallbackStance = pmOutput != null ? pmOutput.getStance() : null;
        String fallbackCoreThesis = pmOutput != null ? pmOutput.getCoreThesis() : null;

        VerdictExtractionResult extraction = extractor.extract(fullOutput, fallbackStance, fallbackCoreThesis);

        BigDecimal entryPrice = qualityEvaluator.referencePrice(context);
        AnalysisQualityVO quality = qualityEvaluator.evaluate(context, extraction, entryPrice);
        Map<String, Object> judgeDecision = judgeDecisionExtractor.extract(fullOutput);
        Map<String, Object> dataSnapshot = buildDataSnapshot(context, judgeDecision);
        dataSnapshot.put("qualityCheck", quality);
        if (!quality.structuredActionAccepted()) {
            extraction.setAction(null);
            extraction.setConfidence(null);
        }

        Boolean inserted = transactionTemplate.execute(status ->
                persistVerdictIfAbsent(context, extraction, entryPrice, dataSnapshot));

        logExtractionResult(context, extraction);
        return Boolean.TRUE.equals(inserted)
                && VerdictExtractionResult.STATUS_SUCCESS.equals(extraction.getStatus())
                && "MATCHED".equals(quality.status());
    }

    private boolean verdictExists(String sessionId) {
        return verdictMapper.selectCount(new LambdaQueryWrapper<AnalysisVerdictEntity>()
                .eq(AnalysisVerdictEntity::getSessionId, sessionId)) > 0;
    }

    private boolean persistVerdictIfAbsent(AnalysisContext context,
                                        VerdictExtractionResult extraction,
                                        BigDecimal entryPrice,
                                        Map<String, Object> dataSnapshot) {
        String sessionId = context.getSessionId();
        if (verdictExists(sessionId)) {
            log.debug("verdict_already_exists_during_persist sessionId={}", sessionId);
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        AnalysisVerdictEntity verdict = AnalysisVerdictEntity.builder()
                .sessionId(sessionId)
                .userId(context.getUserId())
                .stockCode(context.getStockCode())
                .stockName(context.getStockName())
                .strategyId(context.getStrategyId())
                .analysisMode(context.getAnalysisMode())
                .stance(extraction.getStance())
                .action(extraction.getAction())
                .confidence(extraction.getConfidence())
                .horizonDays(extraction.getHorizonDays())
                .entryPrice(entryPrice)
                .targetPrice(extraction.getTargetPrice())
                .stopLossPrice(extraction.getStopLossPrice())
                .coreThesis(extraction.getCoreThesis())
                .riskPoints(extraction.getRiskPoints())
                .watchPoints(extraction.getWatchPoints())
                .dataSnapshot(dataSnapshot)
                .extractionStatus(extraction.getStatus())
                .extractionError(extraction.getErrorMessage())
                .createdAt(now)
                .build();
        if (verdictMapper.insert(verdict) != 1) {
            throw new IllegalStateException("观点未成功保存");
        }

        if (entryPrice != null && !VerdictExtractionResult.STATUS_FAILED.equals(extraction.getStatus())
                && !"CONFLICT".equals(AnalysisQualityVO.fromSnapshot(dataSnapshot).status())) {
            int horizonDays = extraction.getHorizonDays() != null
                    ? extraction.getHorizonDays() : VerdictContract.DEFAULT_HORIZON_DAYS;
            AnalysisVerificationEntity verification = AnalysisVerificationEntity.builder()
                    .verdictId(verdict.getId())
                    .sessionId(sessionId)
                    .userId(context.getUserId())
                    .stockCode(context.getStockCode())
                    .status("PENDING")
                    .verifyAt(now.plusDays(horizonDays))
                    .entryPrice(entryPrice)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            verificationMapper.insert(verification);
        }
        return true;
    }

    private void logExtractionResult(AnalysisContext context, VerdictExtractionResult extraction) {
        String error = truncate(extraction.getErrorMessage(), 300);
        if (VerdictExtractionResult.STATUS_SUCCESS.equals(extraction.getStatus())) {
            log.info("verdict_captured sessionId={} strategyId={} analysisMode={} stance={} action={} "
                            + "confidence={} extractionStatus={}",
                    context.getSessionId(), context.getStrategyId(), context.getAnalysisMode(),
                    extraction.getStance(), extraction.getAction(), extraction.getConfidence(),
                    extraction.getStatus());
            return;
        }
        log.warn("verdict_capture_degraded sessionId={} strategyId={} analysisMode={} stance={} "
                        + "action={} confidence={} extractionStatus={} extractionError={}",
                context.getSessionId(), context.getStrategyId(), context.getAnalysisMode(),
                extraction.getStance(), extraction.getAction(), extraction.getConfidence(),
                extraction.getStatus(), error);
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength) + "...";
    }

    private Map<String, Object> buildDataSnapshot(AnalysisContext context, Map<String, Object> judgeDecision) {
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("traceId", context.getTraceId());
        snapshot.put("stockCode", context.getStockCode());
        snapshot.put("stockName", context.getStockName());
        snapshot.put("snapshotAt", LocalDateTime.now().toString());

        if (context.getQuote() != null && com.agentinvest.agent.core.model.QuoteEvidenceFacts.sameStock(
                context.getQuote().getCode(), context.getStockCode())
                && context.getQuote().getPrice() != null && context.getQuote().getPrice().signum() > 0) {
            snapshot.put("quotePrice", context.getQuote().getPrice());
            snapshot.put("quoteSource", context.getQuote().getSource() == null ? "UNKNOWN" : context.getQuote().getSource());
            snapshot.put("referencePriceBasis", "LIVE_QUOTE");
            snapshot.put("quoteTime", context.getQuote().getTime() != null
                    ? context.getQuote().getTime().toString() : null);
        } else {
            BigDecimal evidencePrice = qualityEvaluator.referencePrice(context);
            if (evidencePrice != null) {
                snapshot.put("quotePrice", evidencePrice);
                snapshot.put("quoteSource", "toolEvidence");
                snapshot.put("referencePriceBasis", "TOOL_QUOTE");
                com.agentinvest.agent.core.model.QuoteEvidenceFacts.collect(context).stream()
                        .filter(e -> e.values().get("price") != null && e.values().get("price").signum() > 0)
                        .findFirst().ifPresent(e -> {
                            // 工具完成时间是采集时间，不能当作交易所报价时间。
                            snapshot.put("quoteCapturedAt", e.capturedAt());
                            snapshot.put("quoteEvidenceId", e.evidenceId());
                        });
            }
        }
        if (context.getDataAsOf() != null) {
            snapshot.put("dataAsOf", context.getDataAsOf());
        }
        Map<String, Object> evidenceCoverage = buildEvidenceCoverage(context, snapshot);
        if (!evidenceCoverage.isEmpty()) {
            snapshot.put("evidenceCoverage", evidenceCoverage);
        }
        if (judgeDecision != null && !judgeDecision.isEmpty()) {
            snapshot.put("judgeDecision", judgeDecision);
        }

        return snapshot;
    }

    private Map<String, Object> buildEvidenceCoverage(AnalysisContext context, Map<String, Object> snapshot) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        copyIfPresent(snapshot, evidence, "snapshotAt");
        copyIfPresent(snapshot, evidence, "dataAsOf");
        copyIfPresent(snapshot, evidence, "quoteTime");

        if (context.getKlineData() != null && !context.getKlineData().isEmpty()) {
            List<LocalDate> dates = context.getKlineData().stream()
                    .filter(Objects::nonNull)
                    .map(KLineData::getDate)
                    .filter(Objects::nonNull)
                    .sorted()
                    .toList();
            evidence.put("klineCount", context.getKlineData().size());
            if (!dates.isEmpty()) {
                evidence.put("klineStartDate", dates.getFirst().toString());
                evidence.put("klineEndDate", dates.getLast().toString());
            }
        }

        if (context.getResearchFreshnessLevel() != null) {
            evidence.put("researchFreshnessLevel", context.getResearchFreshnessLevel());
        }
        if (context.getResearcherFreshnessSummary() != null) {
            evidence.put("researcherFreshnessSummary", context.getResearcherFreshnessSummary());
        }
        if (context.getSentimentDataStatus() != null) {
            evidence.put("sentimentDataStatus", context.getSentimentDataStatus());
        }
        appendResearchReportCoverage(evidence, context.getResearchReports());
        appendGubaPostCoverage(evidence, context.getGubaPosts());
        return evidence;
    }

    private void appendResearchReportCoverage(Map<String, Object> evidence, List<ResearchReport> reports) {
        if (reports == null || reports.isEmpty()) {
            return;
        }
        evidence.put("researchReportCount", reports.size());
        List<String> dates = reports.stream()
                .filter(Objects::nonNull)
                .map(ResearchReport::getPublishDate)
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .sorted()
                .toList();
        if (!dates.isEmpty()) {
            evidence.put("researchReportStartDate", dates.getFirst());
            evidence.put("researchReportEndDate", dates.getLast());
        }
    }

    private void appendGubaPostCoverage(Map<String, Object> evidence, List<GubaPost> posts) {
        if (posts == null || posts.isEmpty()) {
            return;
        }
        evidence.put("gubaPostCount", posts.size());
        List<LocalDateTime> postTimes = posts.stream()
                .filter(Objects::nonNull)
                .map(GubaPost::getPostTime)
                .filter(Objects::nonNull)
                .sorted(Comparator.naturalOrder())
                .toList();
        if (!postTimes.isEmpty()) {
            evidence.put("gubaPostStartTime", postTimes.getFirst().toString());
            evidence.put("gubaPostEndTime", postTimes.getLast().toString());
        }
    }

    private void copyIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
        Object value = source.get(key);
        if (value != null) {
            target.put(key, value);
        }
    }
}
