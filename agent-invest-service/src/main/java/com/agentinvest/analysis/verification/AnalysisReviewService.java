package com.agentinvest.analysis.verification;

import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.agent.core.model.debate.DebaterResult;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.verification.vo.AnalysisReviewDebaterPerformanceVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewDistributionVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewEventVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewEvidenceVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewPerformanceVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewSummaryVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewVO;
import com.agentinvest.analysis.verification.vo.AnalysisReturnComparisonVO;
import com.agentinvest.analysis.verification.vo.AnalysisExcessReturnSummaryVO;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.strategy.StrategyService;
import com.agentinvest.strategy.entity.Strategy;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.KLineData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisReviewService {

    private final AnalysisVerdictMapper verdictMapper;
    private final AnalysisVerificationMapper verificationMapper;
    private final MarketDataService marketDataService;
    private final StrategyService strategyService;
    private final AnalysisSessionMapper sessionMapper;

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Value("${app.analysis-review.max-records:500}")
    private int maxRecords = 500;

    @Value("${app.analysis-verification.neutral-threshold-pct:3}")
    private int neutralThresholdPct = 3;

    public AnalysisReviewVO getReview(AnalysisReviewQuery query) {
        List<AnalysisVerdictEntity> verdicts = queryVerdicts(query);
        Map<String, AnalysisVerificationEntity> verificationMap = queryVerifications(
                verdicts.stream().map(AnalysisVerdictEntity::getSessionId).toList());

        Map<Long, String> strategyNames = resolveStrategyNames(verdicts);
        Map<String, AnalysisSessionEntity> sessionMap = querySessions(
                verdicts.stream().map(AnalysisVerdictEntity::getSessionId).toList());
        List<AnalysisReviewEventVO> events = new ArrayList<>(buildEvents(
                verdicts, verificationMap, strategyNames));
        events.sort(Comparator.comparing(AnalysisReviewEventVO::getAnalysisTime));

        String stockName = verdicts.isEmpty() ? "" : verdicts.getFirst().getStockName();
        List<AnalysisVerdictEntity> validVerdicts = verdicts.stream()
                .filter(v -> VerdictContract.hasExplicitStance(v.getExtractionStatus(), v.getStance()))
                .toList();
        AnalysisReviewSummaryVO summary = buildSummary(validVerdicts, verificationMap);
        AnalysisReviewDistributionVO distributions = buildDistributions(validVerdicts, verificationMap);
        List<AnalysisReviewPerformanceVO> strategySummaries =
                buildStrategySummaries(validVerdicts, verificationMap, strategyNames);
        List<AnalysisReviewPerformanceVO> analysisModeSummaries =
                buildAnalysisModeSummaries(validVerdicts, verificationMap);
        List<AnalysisReviewDebaterPerformanceVO> debateSummaries =
                buildDebateSummaries(validVerdicts, verificationMap, sessionMap);
        List<Map<String, Object>> kline = buildKline(query.stockCode(), query.klineDays());

        return AnalysisReviewVO.builder()
                .stockCode(query.stockCode())
                .stockName(stockName)
                .summary(summary)
                .distributions(distributions)
                .strategySummaries(strategySummaries)
                .analysisModeSummaries(analysisModeSummaries)
                .debateSummaries(debateSummaries)
                .kline(kline)
                .events(events)
                .build();
    }

    private List<AnalysisVerdictEntity> queryVerdicts(AnalysisReviewQuery query) {
        int safeMaxRecords = Math.clamp(maxRecords, 1, 5000);
        LambdaQueryWrapper<AnalysisVerdictEntity> wrapper = new LambdaQueryWrapper<AnalysisVerdictEntity>()
                .eq(AnalysisVerdictEntity::getUserId, query.userId())
                .eq(AnalysisVerdictEntity::getStockCode, query.stockCode())
                .orderByDesc(AnalysisVerdictEntity::getCreatedAt);

        if (query.startTime() != null) wrapper.ge(AnalysisVerdictEntity::getCreatedAt, query.startTime());
        if (query.endTime() != null) wrapper.le(AnalysisVerdictEntity::getCreatedAt, query.endTime());
        if (query.strategyId() != null) wrapper.eq(AnalysisVerdictEntity::getStrategyId, query.strategyId());
        if (query.stance() != null && !query.stance().isBlank()) {
            wrapper.eq(AnalysisVerdictEntity::getStance, query.stance().toUpperCase());
        }
        applyVerificationStatusFilter(wrapper, query.verificationStatus());

        List<AnalysisVerdictEntity> verdicts = new ArrayList<>(
                verdictMapper.selectList(wrapper.last("LIMIT " + safeMaxRecords)));
        verdicts.sort(Comparator.comparing(
                AnalysisVerdictEntity::getCreatedAt,
                Comparator.nullsFirst(Comparator.naturalOrder())));
        return verdicts;
    }

    private void applyVerificationStatusFilter(
            LambdaQueryWrapper<AnalysisVerdictEntity> wrapper, String verificationStatus) {
        if (verificationStatus == null || verificationStatus.isBlank()) {
            return;
        }
        String normalizedStatus = verificationStatus.trim().toUpperCase(java.util.Locale.ROOT);
        // 与复盘统计的 hasExplicitStance 保持一致，在 LIMIT 前排除无效观点。
        wrapper.eq(AnalysisVerdictEntity::getExtractionStatus, VerdictExtractionResult.STATUS_SUCCESS)
                .apply("UPPER(stance) IN ({0}, {1}, {2})", VerdictContract.STANCE_BULLISH,
                        VerdictContract.STANCE_BEARISH, VerdictContract.STANCE_NEUTRAL);
        if ("PENDING".equals(normalizedStatus)) {
            wrapper.apply("""
                    (NOT EXISTS (
                        SELECT 1 FROM analysis_verification verification
                        WHERE verification.verdict_id = analysis_verdict.id
                    ) OR EXISTS (
                        SELECT 1 FROM analysis_verification verification
                        WHERE verification.verdict_id = analysis_verdict.id
                          AND verification.status = {0}
                    ))
                    """, normalizedStatus);
            return;
        }
        wrapper.apply("""
                EXISTS (
                    SELECT 1 FROM analysis_verification verification
                    WHERE verification.verdict_id = analysis_verdict.id
                      AND verification.status = {0}
                )
                """, normalizedStatus);
    }

    public record AnalysisReviewQuery(
            Long userId,
            String stockCode,
            LocalDateTime startTime,
            LocalDateTime endTime,
            Long strategyId,
            String stance,
            String verificationStatus,
            int klineDays
    ) {}

    private Map<String, AnalysisVerificationEntity> queryVerifications(List<String> sessionIds) {
        if (sessionIds.isEmpty()) {
            return Map.of();
        }
        return verificationMapper.selectList(
                        new LambdaQueryWrapper<AnalysisVerificationEntity>()
                                .in(AnalysisVerificationEntity::getSessionId, sessionIds))
                .stream()
                .collect(Collectors.toMap(AnalysisVerificationEntity::getSessionId, v -> v, (a, b) -> a));
    }

    private Map<Long, String> resolveStrategyNames(List<AnalysisVerdictEntity> verdicts) {
        Set<Long> ids = verdicts.stream()
                .map(AnalysisVerdictEntity::getStrategyId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        return strategyService.listByIds(ids).stream()
                .collect(Collectors.toMap(Strategy::getId, Strategy::getName, (a, b) -> a));
    }

    private Map<String, AnalysisSessionEntity> querySessions(List<String> sessionIds) {
        List<String> ids = sessionIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return sessionMapper.selectList(new LambdaQueryWrapper<AnalysisSessionEntity>()
                        .in(AnalysisSessionEntity::getId, ids))
                .stream()
                .collect(Collectors.toMap(AnalysisSessionEntity::getId, s -> s, (a, b) -> a));
    }

    private List<AnalysisReviewEventVO> buildEvents(List<AnalysisVerdictEntity> verdicts,
                                                     Map<String, AnalysisVerificationEntity> verificationMap,
                                                     Map<Long, String> strategyNames) {
        return verdicts.stream().map(v -> {
            AnalysisVerificationEntity ve = verificationMap.get(v.getSessionId());
            LocalDateTime analysisTime = v.getCreatedAt();

            AnalysisReviewEventVO.AnalysisReviewEventVOBuilder builder = AnalysisReviewEventVO.builder()
                    .sessionId(v.getSessionId())
                    .analysisTime(analysisTime != null ? analysisTime.format(DATETIME_FMT) : null)
                    .time(analysisTime != null ? analysisTime.toLocalDate().format(DATE_FMT) : null)
                    .stockCode(v.getStockCode())
                    .stockName(v.getStockName())
                    .strategyId(v.getStrategyId())
                    .strategyName(v.getStrategyId() != null ? strategyNames.get(v.getStrategyId()) : null)
                    .analysisMode(v.getAnalysisMode())
                    .qualityCheck(com.agentinvest.analysis.verification.vo.AnalysisQualityVO.fromSnapshot(v.getDataSnapshot()))
                    .extractionStatus(v.getExtractionStatus())
                    .extractionError(v.getExtractionError())
                    .stance(v.getStance())
                    .action(v.getAction())
                    .confidence(v.getConfidence())
                    .horizonDays(v.getHorizonDays())
                    .entryPrice(v.getEntryPrice())
                    .targetPrice(v.getTargetPrice())
                    .stopLossPrice(v.getStopLossPrice())
                    .coreThesis(v.getCoreThesis())
                    .riskPoints(v.getRiskPoints())
                    .watchPoints(v.getWatchPoints())
                    .judgeDecision(extractJudgeDecision(v))
                    .evidenceCoverage(extractEvidenceCoverage(v));

            if (ve != null && VerdictContract.hasExplicitStance(v.getExtractionStatus(), v.getStance())) {
                builder.verificationStatus(ve.getStatus())
                        .verifiedAt(ve.getVerifiedAt() != null ? ve.getVerifiedAt().format(DATETIME_FMT) : null)
                        .closePrice(ve.getClosePrice())
                        .maxPrice(ve.getMaxPrice())
                        .minPrice(ve.getMinPrice())
                        .returnPct(ve.getReturnPct())
                        .benchmarkReturnPct(ve.getBenchmarkReturnPct())
                        .excessReturnPct(ve.getExcessReturnPct())
                        .returnComparison(AnalysisReturnComparisonVO.fromDetail(ve.getDetail(), ve.getStatus()))
                        .directionHit(ve.getDirectionHit())
                        .targetHit(ve.getTargetHit())
                        .stopLossHit(ve.getStopLossHit())
                        .score(ve.getScore());
            }

            return builder.build();
        }).toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractJudgeDecision(AnalysisVerdictEntity verdict) {
        Map<String, Object> snapshot = verdict.getDataSnapshot();
        if (snapshot == null) {
            return null;
        }
        Object raw = snapshot.get("judgeDecision");
        if (raw instanceof Map<?, ?> map) {
            return map.entrySet().stream()
                    .filter(e -> e.getKey() != null)
                    .collect(Collectors.toMap(
                            e -> String.valueOf(e.getKey()),
                            Map.Entry::getValue,
                            (a, b) -> a,
                            LinkedHashMap::new));
        }
        return null;
    }

    private AnalysisReviewEvidenceVO extractEvidenceCoverage(AnalysisVerdictEntity verdict) {
        Map<String, Object> snapshot = verdict.getDataSnapshot();
        if (snapshot == null) {
            return null;
        }
        Object raw = snapshot.get("evidenceCoverage");
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        return AnalysisReviewEvidenceVO.builder()
                .snapshotAt(stringValue(map.get("snapshotAt")))
                .dataAsOf(stringValue(map.get("dataAsOf")))
                .quoteTime(stringValue(map.get("quoteTime")))
                .klineStartDate(stringValue(map.get("klineStartDate")))
                .klineEndDate(stringValue(map.get("klineEndDate")))
                .klineCount(intValue(map.get("klineCount")))
                .researchFreshnessLevel(stringValue(map.get("researchFreshnessLevel")))
                .researcherFreshnessSummary(stringValue(map.get("researcherFreshnessSummary")))
                .sentimentDataStatus(stringValue(map.get("sentimentDataStatus")))
                .researchReportCount(intValue(map.get("researchReportCount")))
                .researchReportStartDate(stringValue(map.get("researchReportStartDate")))
                .researchReportEndDate(stringValue(map.get("researchReportEndDate")))
                .gubaPostCount(intValue(map.get("gubaPostCount")))
                .gubaPostStartTime(stringValue(map.get("gubaPostStartTime")))
                .gubaPostEndTime(stringValue(map.get("gubaPostEndTime")))
                .build();
    }

    private AnalysisReviewSummaryVO buildSummary(List<AnalysisVerdictEntity> verdicts,
                                                  Map<String, AnalysisVerificationEntity> verificationMap) {
        if (verdicts.isEmpty()) {
            return AnalysisReviewSummaryVO.builder()
                    .analysisCount(0).verifiedCount(0).pendingCount(0)
                    .excessReturnSummary(AnalysisExcessReturnSummaryVO.fromVerifications(List.of()))
                    .directionHitRate(BigDecimal.ZERO).targetHitRate(BigDecimal.ZERO)
                    .avgReturnPct(BigDecimal.ZERO).avgScore(BigDecimal.ZERO)
                    .sampleWarning(true)
                    .build();
        }

        List<AnalysisVerificationEntity> verified = verdicts.stream()
                .map(v -> verificationMap.get(v.getSessionId()))
                .filter(Objects::nonNull)
                .filter(v -> "VERIFIED".equals(v.getStatus()))
                .toList();

        int verifiedCount = verified.size();
        int pendingCount = (int) verdicts.stream()
                .map(v -> verificationMap.get(v.getSessionId()))
                .filter(v -> v == null || "PENDING".equals(v.getStatus()))
                .count();

        long directionHits = verified.stream().filter(v -> Boolean.TRUE.equals(v.getDirectionHit())).count();
        long targetable = verified.stream().filter(v -> v.getTargetHit() != null).count();
        long targetHits = verified.stream().filter(v -> Boolean.TRUE.equals(v.getTargetHit())).count();

        BigDecimal avgReturn = verifiedCount > 0
                ? verified.stream().map(AnalysisVerificationEntity::getReturnPct)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
                        .divide(BigDecimal.valueOf(verifiedCount), 4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        BigDecimal avgScore = verifiedCount > 0
                ? verified.stream().map(AnalysisVerificationEntity::getScore)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
                        .divide(BigDecimal.valueOf(verifiedCount), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        AnalysisVerdictEntity latest = verdicts.getLast();

        return AnalysisReviewSummaryVO.builder()
                .excessReturnSummary(AnalysisExcessReturnSummaryVO.fromVerifications(verified))
                .analysisCount(verdicts.size())
                .verifiedCount(verifiedCount)
                .pendingCount(pendingCount)
                .directionHitRate(verifiedCount > 0
                        ? BigDecimal.valueOf(directionHits).divide(BigDecimal.valueOf(verifiedCount), 4, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO)
                .targetHitRate(targetable > 0
                        ? BigDecimal.valueOf(targetHits).divide(BigDecimal.valueOf(targetable), 4, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO)
                .avgReturnPct(avgReturn)
                .avgScore(avgScore)
                .latestStance(latest.getStance())
                .latestAction(latest.getAction())
                .latestConfidence(latest.getConfidence())
                .sampleWarning(verifiedCount < 3)
                .build();
    }

    private AnalysisReviewDistributionVO buildDistributions(List<AnalysisVerdictEntity> verdicts,
                                                             Map<String, AnalysisVerificationEntity> verificationMap) {
        Map<String, Integer> stanceDist = new LinkedHashMap<>();
        stanceDist.put("BULLISH", 0);
        stanceDist.put("BEARISH", 0);
        stanceDist.put("NEUTRAL", 0);
        verdicts.forEach(v -> stanceDist.merge(v.getStance(), 1, Integer::sum));

        Map<String, Integer> statusDist = new LinkedHashMap<>();
        statusDist.put("PENDING", 0);
        statusDist.put("VERIFIED", 0);
        statusDist.put("SKIPPED", 0);
        statusDist.put("FAILED", 0);
        verdicts.forEach(v -> {
            AnalysisVerificationEntity ve = verificationMap.get(v.getSessionId());
            String status = ve != null ? ve.getStatus() : "PENDING";
            statusDist.merge(status, 1, Integer::sum);
        });

        Map<String, Integer> hitDist = new LinkedHashMap<>();
        hitDist.put("HIT", 0);
        hitDist.put("MISS", 0);
        verdicts.stream()
                .map(v -> verificationMap.get(v.getSessionId()))
                .filter(v -> v != null && "VERIFIED".equals(v.getStatus()))
                .forEach(v -> hitDist.merge(Boolean.TRUE.equals(v.getDirectionHit()) ? "HIT" : "MISS", 1, Integer::sum));

        return AnalysisReviewDistributionVO.builder()
                .stance(stanceDist)
                .status(statusDist)
                .hit(hitDist)
                .build();
    }

    private List<AnalysisReviewPerformanceVO> buildStrategySummaries(
            List<AnalysisVerdictEntity> verdicts,
            Map<String, AnalysisVerificationEntity> verificationMap,
            Map<Long, String> strategyNames) {
        Map<String, List<AnalysisVerdictEntity>> grouped = verdicts.stream()
                .collect(Collectors.groupingBy(
                        v -> v.getStrategyId() == null ? "DEFAULT" : String.valueOf(v.getStrategyId()),
                        LinkedHashMap::new,
                        Collectors.toList()));
        return grouped.entrySet().stream()
                .map(entry -> {
                    String key = entry.getKey();
                    String label = "DEFAULT".equals(key)
                            ? "默认策略"
                            : strategyNames.getOrDefault(Long.valueOf(key), "策略 " + key);
                    return buildPerformance("strategy", key, label, entry.getValue(), verificationMap);
                })
                .sorted(Comparator
                        .comparingInt(AnalysisReviewPerformanceVO::getVerifiedCount)
                        .thenComparingInt(AnalysisReviewPerformanceVO::getAnalysisCount)
                        .reversed())
                .toList();
    }

    private List<AnalysisReviewPerformanceVO> buildAnalysisModeSummaries(
            List<AnalysisVerdictEntity> verdicts,
            Map<String, AnalysisVerificationEntity> verificationMap) {
        Map<String, List<AnalysisVerdictEntity>> grouped = verdicts.stream()
                .collect(Collectors.groupingBy(
                        v -> v.getAnalysisMode() == null || v.getAnalysisMode().isBlank()
                                ? "PIPELINE" : v.getAnalysisMode(),
                        LinkedHashMap::new,
                        Collectors.toList()));
        return grouped.entrySet().stream()
                .map(entry -> buildPerformance(
                        "analysisMode",
                        entry.getKey(),
                        analysisModeLabel(entry.getKey()),
                        entry.getValue(),
                        verificationMap))
                .sorted(Comparator.comparingInt(AnalysisReviewPerformanceVO::getAnalysisCount).reversed())
                .toList();
    }

    private List<AnalysisReviewDebaterPerformanceVO> buildDebateSummaries(
            List<AnalysisVerdictEntity> verdicts,
            Map<String, AnalysisVerificationEntity> verificationMap,
            Map<String, AnalysisSessionEntity> sessionMap) {
        Map<String, DebaterStats> statsMap = new LinkedHashMap<>();
        for (AnalysisVerdictEntity verdict : verdicts) {
            AnalysisSessionEntity session = sessionMap.get(verdict.getSessionId());
            if (!isDebateMode(verdict, session)) {
                continue;
            }
            if (session == null || session.getDebateHistory() == null || session.getDebateHistory().isEmpty()) {
                continue;
            }
            Map<String, DebaterResult> latestResults = latestDebaterResults(session.getDebateHistory());
            if (latestResults.isEmpty()) {
                continue;
            }
            Map<String, Object> judgeDecision = extractJudgeDecision(verdict);
            Set<String> adopted = stringSet(judgeDecision, "adoptedDebaters");
            Set<String> rejected = stringSet(judgeDecision, "rejectedDebaters");
            AnalysisVerificationEntity verification = verificationMap.get(verdict.getSessionId());
            boolean verified = verification != null && "VERIFIED".equals(verification.getStatus());
            for (DebaterResult result : latestResults.values()) {
                String debaterId = result.getDebaterId();
                DebaterStats stats = statsMap.computeIfAbsent(
                        debaterStatsKey(result), key -> new DebaterStats(debaterId));
                stats.providerId = firstPresent(stats.providerId, result.getProviderId());
                stats.providerLabel = firstPresent(stats.providerLabel, result.getProviderLabel());
                stats.modelName = firstPresent(stats.modelName, result.getModelName());
                stats.analysisCount++;
                if (adopted.contains(debaterId)) {
                    stats.adoptedCount++;
                }
                if (rejected.contains(debaterId)) {
                    stats.rejectedCount++;
                }
                if (verified) {
                    stats.verifiedCount++;
                    if (isDebaterDirectionHit(result.getStance(), verification.getReturnPct())) {
                        stats.directionHits++;
                    }
                    if (verification.getReturnPct() != null) {
                        stats.returns.add(verification.getReturnPct());
                    }
                    if (verification.getScore() != null) {
                        stats.scores.add(verification.getScore());
                    }
                }
            }
        }
        return statsMap.values().stream()
                .map(DebaterStats::toVO)
                .sorted(Comparator
                        .comparingInt(AnalysisReviewDebaterPerformanceVO::getVerifiedCount)
                        .thenComparingInt(AnalysisReviewDebaterPerformanceVO::getAdoptedCount)
                        .thenComparingInt(AnalysisReviewDebaterPerformanceVO::getAnalysisCount)
                        .reversed())
                .toList();
    }

    private Map<String, DebaterResult> latestDebaterResults(List<?> rounds) {
        Map<String, DebaterResult> results = new LinkedHashMap<>();
        for (Object rawRound : rounds) {
            for (Object rawResult : extractRoundResults(rawRound)) {
                DebaterResult result = normalizeDebaterResult(rawResult);
                if (result == null || result.isFailed() || result.getDebaterId() == null
                        || result.getDebaterId().isBlank()) {
                    continue;
                }
                results.put(result.getDebaterId(), result);
            }
        }
        return results;
    }

    private List<?> extractRoundResults(Object rawRound) {
        if (rawRound instanceof DebateRound round) {
            return round.getResults() == null ? List.of() : round.getResults();
        }
        if (rawRound instanceof Map<?, ?> map) {
            Object rawResults = map.get("results");
            return rawResults instanceof List<?> list ? list : List.of();
        }
        return List.of();
    }

    private DebaterResult normalizeDebaterResult(Object rawResult) {
        if (rawResult instanceof DebaterResult result) {
            return result;
        }
        if (!(rawResult instanceof Map<?, ?> map)) {
            return null;
        }
        return DebaterResult.builder()
                .debaterId(stringField(map, "debaterId"))
                .providerId(stringField(map, "providerId"))
                .providerLabel(stringField(map, "providerLabel"))
                .modelName(stringField(map, "modelName"))
                .stance(stringField(map, "stance"))
                .confidence(doubleField(map, "confidence"))
                .coreArgument(stringField(map, "coreArgument"))
                .fullOutput(stringField(map, "fullOutput"))
                .failed(booleanField(map, "failed"))
                .failureReason(stringField(map, "failureReason"))
                .build();
    }

    private String stringField(Map<?, ?> map, String key) {
        Object value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private Double doubleField(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Double.valueOf(text);
            } catch (NumberFormatException _) {
                return null;
            }
        }
        return null;
    }

    private boolean booleanField(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value instanceof String text && Boolean.parseBoolean(text);
    }

    private String debaterStatsKey(DebaterResult result) {
        return String.join("|",
                blankToUnknown(result.getDebaterId()),
                blankToUnknown(result.getProviderId()),
                blankToUnknown(result.getModelName()));
    }

    private String blankToUnknown(String value) {
        return value == null || value.isBlank() ? "UNKNOWN" : value;
    }

    private String firstPresent(String existing, String candidate) {
        return existing != null && !existing.isBlank() ? existing : candidate;
    }

    private boolean isDebateMode(AnalysisVerdictEntity verdict, AnalysisSessionEntity session) {
        return "DEBATE".equalsIgnoreCase(verdict.getAnalysisMode())
                || (session != null && "DEBATE".equalsIgnoreCase(session.getAnalysisMode()));
    }

    private boolean isDebaterDirectionHit(String stance, BigDecimal returnPct) {
        if (stance == null || returnPct == null) {
            return false;
        }
        return switch (stance.toUpperCase()) {
            case "BULLISH" -> returnPct.compareTo(BigDecimal.ZERO) > 0;
            case "BEARISH" -> returnPct.compareTo(BigDecimal.ZERO) < 0;
            case "NEUTRAL" -> returnPct.abs().compareTo(BigDecimal.valueOf(neutralThresholdPct)) <= 0;
            default -> false;
        };
    }

    private Set<String> stringSet(Map<String, Object> source, String key) {
        if (source == null) {
            return Set.of();
        }
        Object value = source.get(key);
        if (!(value instanceof List<?> list)) {
            return Set.of();
        }
        return list.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
    }

    private AnalysisReviewPerformanceVO buildPerformance(
            String dimension,
            String key,
            String label,
            List<AnalysisVerdictEntity> verdicts,
            Map<String, AnalysisVerificationEntity> verificationMap) {
        List<AnalysisVerificationEntity> verified = verdicts.stream()
                .map(v -> verificationMap.get(v.getSessionId()))
                .filter(Objects::nonNull)
                .filter(v -> "VERIFIED".equals(v.getStatus()))
                .toList();
        int verifiedCount = verified.size();
        long directionHits = verified.stream()
                .filter(v -> Boolean.TRUE.equals(v.getDirectionHit()))
                .count();
        BigDecimal avgReturn = average(
                verified.stream().map(AnalysisVerificationEntity::getReturnPct).toList(),
                4);
        BigDecimal avgScore = average(
                verified.stream().map(AnalysisVerificationEntity::getScore).toList(),
                2);
        return AnalysisReviewPerformanceVO.builder()
                .dimension(dimension)
                .key(key)
                .label(label)
                .analysisCount(verdicts.size())
                .verifiedCount(verifiedCount)
                .directionHitRate(verifiedCount > 0
                        ? BigDecimal.valueOf(directionHits)
                        .divide(BigDecimal.valueOf(verifiedCount), 4, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO)
                .avgReturnPct(avgReturn)
                .avgScore(avgScore)
                .sampleWarning(verifiedCount < 3)
                .build();
    }

    private BigDecimal average(List<BigDecimal> values, int scale) {
        List<BigDecimal> present = values.stream().filter(Objects::nonNull).toList();
        if (present.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return present.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(present.size()), scale, RoundingMode.HALF_UP);
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Integer intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.valueOf(text);
            } catch (NumberFormatException _) {
                return null;
            }
        }
        return null;
    }

    private static class DebaterStats {
        private final String debaterId;
        private String providerId;
        private String providerLabel;
        private String modelName;
        private int analysisCount;
        private int verifiedCount;
        private int directionHits;
        private int adoptedCount;
        private int rejectedCount;
        private final List<BigDecimal> returns = new ArrayList<>();
        private final List<BigDecimal> scores = new ArrayList<>();

        private DebaterStats(String debaterId) {
            this.debaterId = debaterId;
        }

        private AnalysisReviewDebaterPerformanceVO toVO() {
            return AnalysisReviewDebaterPerformanceVO.builder()
                    .debaterId(debaterId)
                    .providerId(providerId)
                    .providerLabel(providerLabel)
                    .modelName(modelName)
                    .analysisCount(analysisCount)
                    .verifiedCount(verifiedCount)
                    .adoptedCount(adoptedCount)
                    .rejectedCount(rejectedCount)
                    .directionHitRate(verifiedCount > 0
                            ? BigDecimal.valueOf(directionHits)
                            .divide(BigDecimal.valueOf(verifiedCount), 4, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO)
                    .avgReturnPct(avg(returns, 4))
                    .avgScore(avg(scores, 2))
                    .sampleWarning(verifiedCount < 3)
                    .build();
        }

        private BigDecimal avg(List<BigDecimal> values, int scale) {
            if (values.isEmpty()) {
                return BigDecimal.ZERO;
            }
            return values.stream()
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(values.size()), scale, RoundingMode.HALF_UP);
        }
    }

    private String analysisModeLabel(String mode) {
        return switch (mode) {
            case "DEBATE" -> "辩论模式";
            case "PIPELINE" -> "流水线模式";
            default -> mode;
        };
    }

    private List<Map<String, Object>> buildKline(String stockCode, int klineDays) {
        try {
            List<KLineData> klines = marketDataService.getKLineData(stockCode, "day", klineDays);
            if (klines == null || klines.isEmpty()) {
                return List.of();
            }
            return klines.stream().map(k -> {
                Map<String, Object> bar = new LinkedHashMap<>();
                bar.put("time", k.getDate().format(DATE_FMT));
                bar.put("open", k.getOpen());
                bar.put("high", k.getHigh());
                bar.put("low", k.getLow());
                bar.put("close", k.getClose());
                return bar;
            }).toList();
        } catch (Exception e) {
            log.warn("failed_to_load_kline_for_review stockCode={} error={}", stockCode, e.getMessage());
            return List.of();
        }
    }
}
