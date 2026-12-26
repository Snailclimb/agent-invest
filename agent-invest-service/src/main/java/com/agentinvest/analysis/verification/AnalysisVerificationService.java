package com.agentinvest.analysis.verification;

import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationSummaryVO;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationVO;
import com.agentinvest.analysis.verification.vo.AnalysisReturnComparisonVO;
import com.agentinvest.analysis.verification.vo.AnalysisExcessReturnSummaryVO;
import com.agentinvest.analysis.verification.vo.AnalysisVerdictVO;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureReason;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureDiagnosticsVO;
import com.agentinvest.market.kline.KLineQueryResult;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.KLineData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisVerificationService {

    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_VERIFIED = "VERIFIED";
    private static final String STATUS_SKIPPED = "SKIPPED";
    private static final String STATUS_FAILED = "FAILED";
    private static final String ERROR_KLINE_DATA_EMPTY = "kline data is empty";
    private static final String ERROR_KLINE_INSUFFICIENT = "insufficient kline data";
    private static final String DETAIL_KLINE_INSUFFICIENT_SINCE = "klineInsufficientSince";

    private final AnalysisVerificationMapper verificationMapper;
    private final AnalysisVerdictMapper verdictMapper;
    private final MarketDataService marketDataService;

    @Value("${app.analysis-verification.neutral-threshold-pct:3}")
    private int neutralThresholdPct;

    @Value("${app.analysis-verification.default-horizon-days:5}")
    private int defaultHorizonDays;

    @Value("${app.analysis-verification.kline-tolerance-days:3}")
    private int klineToleranceDays;

    @Value("${app.analysis-verification.max-kline-lookback-days:365}")
    private int maxKlineLookbackDays;

    @Value("${app.analysis-verification.benchmark-stock-code:sh000300}")
    private String benchmarkStockCode;

    @Value("${app.analysis-verification.backlog-overdue-days:1}")
    private int backlogOverdueDays;

    // 生产入口仅由同包协调器调用，必须显式提供本次租约有效性信号。
    BatchResult verifyDueItems(int limit, VerificationRunControl control) {
        if (!control.isActive()) return new BatchResult(0, 0);
        LocalDateTime now = LocalDateTime.now();
        List<AnalysisVerificationEntity> pending = verificationMapper.selectList(
                new LambdaQueryWrapper<AnalysisVerificationEntity>()
                        .le(AnalysisVerificationEntity::getVerifyAt, now)
                        .and(wrapper -> wrapper
                                .eq(AnalysisVerificationEntity::getStatus, STATUS_PENDING)
                                .or()
                                .eq(AnalysisVerificationEntity::getStatus, STATUS_FAILED)
                                .eq(AnalysisVerificationEntity::getErrorMessage, ERROR_KLINE_DATA_EMPTY))
                        .last("LIMIT " + limit));

        return verifyItems(pending, control);
    }

    BatchResult retrySession(Long userId, String sessionId, VerificationRunControl control) {
        if (!control.isActive()) return new BatchResult(0, 0);
        AnalysisVerificationEntity task = findBySessionId(userId, sessionId);
        if (task == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "验证记录不存在或无权限访问");
        }
        if (!STATUS_FAILED.equals(task.getStatus()) && !STATUS_SKIPPED.equals(task.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "只有验证异常或数据不足的记录可以补跑");
        }
        return verifyItems(List.of(task), control);
    }

    private BatchResult verifyItems(List<AnalysisVerificationEntity> pending, VerificationRunControl control) {
        if (pending.isEmpty() || !control.isActive()) return new BatchResult(0, 0);

        VerificationRunContext runContext = new VerificationRunContext(loadVerdicts(pending), control);
        int processed = 0;
        int stale = 0;
        for (AnalysisVerificationEntity v : pending) {
            if (!control.isActive()) break;
            String expectedStatus = v.getStatus();
            Long expectedVersion = v.getVersion();
            try {
                processOne(v, runContext);
            } catch (VerificationRunControl.LeaseLostException e) {
                break;
            } catch (Exception e) {
                if (!control.isActive()) break;
                log.warn("verification_failed verdictId={} error={}", v.getVerdictId(), e.getMessage(), e);
                markFailed(v, e.getMessage());
            }
            if (!control.isActive()) break;
            // 写入异常交给批次调用方处理；不得转成无条件 FAILED 更新或重新覆盖。
            if (verificationMapper.updateResultIfCurrent(v, expectedStatus, expectedVersion) == 1) {
                processed++;
                log.info("verification_result_saved verdictId={} status={}", v.getVerdictId(), v.getStatus());
            } else {
                stale++;
                log.info("verification_result_stale verdictId={} expectedStatus={} expectedVersion={}",
                        v.getVerdictId(), expectedStatus, expectedVersion);
            }
        }
        return new BatchResult(processed, stale);
    }

    record BatchResult(int processed, int stale) {}

    private Map<Long, AnalysisVerdictEntity> loadVerdicts(List<AnalysisVerificationEntity> pending) {
        Set<Long> verdictIds = pending.stream()
                .map(AnalysisVerificationEntity::getVerdictId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (verdictIds.isEmpty()) {
            return Map.of();
        }
        return verdictMapper.selectByIds(verdictIds).stream()
                .collect(Collectors.toMap(
                        AnalysisVerdictEntity::getId,
                        Function.identity(),
                        (left, right) -> left));
    }

    private void processOne(AnalysisVerificationEntity verification, VerificationRunContext runContext) {
        AnalysisVerdictEntity verdict = runContext.verdicts().get(verification.getVerdictId());
        if (verdict == null) {
            markFailed(verification, "verdict not found");
            return;
        }
        // 旧版可能已按正文推断的方向排队，定时验证和手工补跑都不能给这类任务打分。
        if (!VerdictContract.hasExplicitStance(verdict.getExtractionStatus(), verdict.getStance())) {
            verification.setStatus(STATUS_SKIPPED);
            verification.setErrorMessage("missing explicit verdict stance");
            verification.setDirectionHit(null);
            verification.setTargetHit(null);
            verification.setStopLossHit(null);
            verification.setScore(null);
            verification.setUpdatedAt(LocalDateTime.now());
            return;
        }

        BigDecimal entryPrice = verification.getEntryPrice() != null
                ? verification.getEntryPrice() : verdict.getEntryPrice();
        if (entryPrice == null || entryPrice.compareTo(BigDecimal.ZERO) <= 0) {
            markFailed(verification, "entryPrice is null or zero");
            return;
        }

        int horizonDays = verdict.getHorizonDays() != null ? verdict.getHorizonDays() : defaultHorizonDays;
        LocalDate analysisDate = resolveAnalysisDate(verdict, verification);
        int lookbackDays = calculateLookbackDays(analysisDate, horizonDays);
        KLineQueryResult klineResult = getKlineResult(runContext, verdict.getStockCode(), lookbackDays);
        if (klineResult.retryableFailure()) {
            markKlineQueryFailure(verification, klineResult.outcome(), klineResult);
            return;
        }
        if (!klineResult.data().isEmpty() && !klineResult.comparableToQuotedPrice()) {
            markKlineQueryFailure(verification, "incompatible_basis", klineResult);
            return;
        }
        List<KLineData> klines = klineResult.data();
        if (klines.isEmpty()) {
            markKlineUnavailable(verification, ERROR_KLINE_DATA_EMPTY);
            return;
        }
        List<KLineData> window = filterWindow(klines, analysisDate, horizonDays);

        if (window.size() < horizonDays) {
            markKlineUnavailable(verification, ERROR_KLINE_INSUFFICIENT);
            return;
        }

        BigDecimal closePrice = window.getLast().getClose();
        BigDecimal maxPrice = window.stream()
                .map(KLineData::getHigh)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(closePrice);
        BigDecimal minPrice = window.stream()
                .map(KLineData::getLow)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(closePrice);

        VerificationResult result = VerificationResult.calculate(
                verdict.getStance(), entryPrice, verdict.getTargetPrice(), verdict.getStopLossPrice(),
                closePrice, maxPrice, minPrice, neutralThresholdPct);
        LocalDate windowEndDate = window.getLast().getDate();
        BenchmarkReturn benchmark = resolveBenchmarkReturn(runContext, analysisDate, windowEndDate, lookbackDays);
        Map<String, Object> detail = result.getDetail();
        detail.put("calculationVersion", "ALIGNED_UNADJUSTED_WINDOW_V3");
        detail.put("analysisDate", analysisDate.toString());
        detail.put("stockWindowStartDate", window.getFirst().getDate().toString());
        detail.put("stockWindowEndDate", windowEndDate.toString());
        detail.put("stockKlineSource", klineResult.source());
        detail.put("stockKlineOutcome", klineResult.outcome());
        detail.put("stockPriceBasis", klineResult.adjustment().name());
        detail.put("returnBasis", "PRICE_CHANGE_ONLY_NO_CORPORATE_ACTIONS");
        Map<String, Object> snapshot = verdict.getDataSnapshot() == null ? Map.of() : verdict.getDataSnapshot();
        detail.put("referencePriceTime", snapshot.get("quoteTime"));
        detail.put("referenceCapturedAt", snapshot.get("quoteCapturedAt"));
        detail.put("referencePriceSource", snapshot.getOrDefault("quoteSource", "UNKNOWN"));
        detail.put("referencePriceBasis", snapshot.getOrDefault("referencePriceBasis", "UNKNOWN"));
        detail.put("benchmarkStockCode", benchmarkStockCode);
        detail.put("benchmarkStartDate", benchmark.startDate() == null ? null : benchmark.startDate().toString());
        detail.put("benchmarkEndDate", benchmark.endDate() == null ? null : benchmark.endDate().toString());
        detail.put("benchmarkKlineSource", benchmark.source());
        detail.put("benchmarkReturnPct", benchmark.returnPct());
        detail.put("benchmarkUnavailableReason", benchmark.unavailableReason());
        detail.put("comparisonStatus", "NOT_COMPARABLE");
        detail.put("comparisonBasis", "FROZEN_REFERENCE_VS_BENCHMARK_DAILY_CLOSE");
        detail.put("comparisonReasonCode", benchmark.returnPct() == null
                ? "BENCHMARK_UNAVAILABLE" : "REFERENCE_BASIS_UNCONFIRMED");
        detail.put("comparisonReason", benchmark.returnPct() == null
                ? "基准数据不足或查询失败，无法计算同截止日基准收益。"
                : "参考报价尚未确认为同起点收盘价，且未计入分红、拆并股等公司行动；不发布严格超额收益。");

        verification.setStatus(STATUS_VERIFIED);
        verification.setVerifiedAt(LocalDateTime.now());
        verification.setClosePrice(closePrice);
        verification.setMaxPrice(maxPrice);
        verification.setMinPrice(minPrice);
        verification.setReturnPct(result.getReturnPct());
        verification.setBenchmarkReturnPct(benchmark.returnPct());
        verification.setExcessReturnPct(null);
        verification.setDirectionHit(result.getDirectionHit());
        verification.setTargetHit(result.getTargetHit());
        verification.setStopLossHit(result.getStopLossHit());
        verification.setScore(result.getScore());
        verification.setDetail(result.getDetail());
        verification.setErrorMessage(null);
        verification.setUpdatedAt(LocalDateTime.now());

    }

    private KLineQueryResult getKlineResult(
            VerificationRunContext runContext, String stockCode, int lookbackDays) {
        runContext.control().checkActive();
        KLineQueryResult result = runContext.klineCache().computeIfAbsent(new KlineCacheKey(stockCode, lookbackDays),
                key -> marketDataService.getUnadjustedKLineDataResult(key.stockCode(), "day", key.lookbackDays()));
        runContext.control().checkActive();
        return result;
    }

    private BenchmarkReturn resolveBenchmarkReturn(
            VerificationRunContext runContext, LocalDate analysisDate, LocalDate windowEndDate, int lookbackDays) {
        try {
            KLineQueryResult queryResult = getKlineResult(runContext, benchmarkStockCode, lookbackDays);
            if (queryResult.retryableFailure()) {
                return new BenchmarkReturn(null, null, null, queryResult.source(),
                        "QUERY_" + queryResult.outcome().toUpperCase(java.util.Locale.ROOT));
            }
            if (!queryResult.data().isEmpty() && !queryResult.comparableToQuotedPrice()) {
                return new BenchmarkReturn(null, null, null, queryResult.source(), "INCOMPATIBLE_PRICE_BASIS");
            }
            List<KLineData> klines = queryResult.data().stream()
                    .filter(k -> k.getDate() != null && k.getClose() != null)
                    .sorted(Comparator.comparing(KLineData::getDate))
                    .toList();
            KLineData start = klines.stream().filter(k -> !k.getDate().isAfter(analysisDate))
                    .reduce((first, second) -> second).orElse(null);
            KLineData end = klines.stream().filter(k -> k.getDate().equals(windowEndDate))
                    .findFirst().orElse(null);
            String reason = klines.isEmpty() ? "EMPTY_DATA" : start == null ? "MISSING_START_CLOSE"
                    : end == null ? "MISSING_END_CLOSE"
                    : start.getClose().signum() <= 0 || end.getClose().signum() <= 0 ? "INVALID_PRICE" : null;
            BigDecimal returnPct = reason == null ? end.getClose().subtract(start.getClose())
                    .multiply(BigDecimal.valueOf(100))
                    .divide(start.getClose(), 4, RoundingMode.HALF_UP) : null;
            return new BenchmarkReturn(returnPct, start == null ? null : start.getDate(),
                    end == null ? null : end.getDate(), queryResult.source(), reason);
        } catch (VerificationRunControl.LeaseLostException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("benchmark_return_failed benchmark={} error={}", benchmarkStockCode, ex.getMessage(), ex);
            return new BenchmarkReturn(null, null, null, "UNKNOWN", "QUERY_ERROR");
        }
    }

    private List<KLineData> filterWindow(List<KLineData> klines, LocalDate afterDate, int horizonDays) {
        return klines.stream()
                .filter(k -> k.getDate() != null && k.getClose() != null)
                .sorted(Comparator.comparing(KLineData::getDate))
                .filter(k -> k.getDate().isAfter(afterDate))
                .limit(horizonDays)
                .toList();
    }

    private LocalDate resolveAnalysisDate(AnalysisVerdictEntity verdict, AnalysisVerificationEntity verification) {
        if (verdict.getCreatedAt() != null) {
            return verdict.getCreatedAt().toLocalDate();
        }
        if (verification.getCreatedAt() != null) {
            return verification.getCreatedAt().toLocalDate();
        }
        int horizonDays = verdict.getHorizonDays() != null ? verdict.getHorizonDays() : defaultHorizonDays;
        return verification.getVerifyAt() != null
                ? verification.getVerifyAt().minusDays(horizonDays).toLocalDate()
                : LocalDate.now();
    }

    private int calculateLookbackDays(LocalDate analysisDate, int horizonDays) {
        long elapsedDays = Math.max(0, ChronoUnit.DAYS.between(analysisDate, LocalDate.now()));
        long requestedDays = elapsedDays + horizonDays + 10L;
        long minDays = horizonDays + 5L;
        long bounded = Math.max(minDays, Math.min(requestedDays, maxKlineLookbackDays));
        return (int) bounded;
    }

    private void markKlineUnavailable(AnalysisVerificationEntity verification, String errorMessage) {
        LocalDateTime now = LocalDateTime.now();
        // horizonDays represents trading bars. A calendar-day deadline must not discard a
        // verdict merely because weekends/holidays left fewer bars than the requested horizon.
        if (ERROR_KLINE_INSUFFICIENT.equals(errorMessage)) {
            markInsufficientKline(verification, now);
            return;
        }
        LocalDateTime toleranceDeadline = verification.getVerifyAt() != null
                ? verification.getVerifyAt().plusDays(klineToleranceDays)
                : now.plusDays(klineToleranceDays);
        if (now.isBefore(toleranceDeadline)) {
            log.debug("verification_kline_unavailable_retry verdictId={} reason={}",
                    verification.getVerdictId(), errorMessage);
            verification.setStatus(STATUS_PENDING);
            verification.setErrorMessage(errorMessage);
            verification.setUpdatedAt(now);
            return;
        }
        verification.setStatus(STATUS_SKIPPED);
        verification.setErrorMessage(errorMessage + " after tolerance");
        verification.setUpdatedAt(now);
    }

    private void markInsufficientKline(
            AnalysisVerificationEntity verification, LocalDateTime now) {
        Map<String, Object> detail = verification.getDetail() == null
                ? new HashMap<>()
                : new HashMap<>(verification.getDetail());
        if (parseDateTime(detail.get(DETAIL_KLINE_INSUFFICIENT_SINCE)) == null) {
            detail.put(DETAIL_KLINE_INSUFFICIENT_SINCE, now.toString());
        }
        verification.setStatus(STATUS_PENDING);
        verification.setErrorMessage(ERROR_KLINE_INSUFFICIENT);
        verification.setDetail(detail);
        verification.setVerifyAt(now.plusDays(1));
        verification.setUpdatedAt(now);
    }

    private LocalDateTime parseDateTime(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(String.valueOf(value));
        } catch (RuntimeException ex) {
            log.debug("verification_detail_datetime_invalid value={}", value);
            return null;
        }
    }

    private void markKlineQueryFailure(
            AnalysisVerificationEntity verification, String outcome, KLineQueryResult result) {
        Instant observedAt = Instant.now();
        LocalDateTime now = LocalDateTime.ofInstant(observedAt, ZoneId.systemDefault());
        Map<String, Object> detail = verification.getDetail() == null
                ? new HashMap<>()
                : new HashMap<>(verification.getDetail());
        String firstFailureKey = AnalysisVerificationFailureDiagnosticsVO.FIRST_FAILURE_KEY;
        LocalDateTime failureSince = parseDateTime(detail.get(firstFailureKey));
        if (failureSince == null) {
            failureSince = now;
            detail.put(firstFailureKey, now.toString());
            // 保留原来的本地时间作为重试窗口起点，另存带时区的诊断时间。
            detail.put(AnalysisVerificationFailureDiagnosticsVO.FIRST_FAILURE_INSTANT_KEY, observedAt.toString());
        }
        boolean queryFailed = result.data().isEmpty();
        detail.put(AnalysisVerificationFailureDiagnosticsVO.LATEST_FAILURE_KEY,
                AnalysisVerificationFailureDiagnosticsVO.latestFailureDetail(outcome,
                        queryFailed ? result.failureSource() : result.source(),
                        queryFailed ? result.failureReason() : null, observedAt, queryFailed ? result.retryAt() : null));
        LocalDateTime retryDeadline = failureSince.plusDays(Math.max(1, klineToleranceDays));
        boolean retryExpired = !now.isBefore(retryDeadline);
        String errorMessage = "kline query " + outcome;
        verification.setStatus(retryExpired ? STATUS_FAILED : STATUS_PENDING);
        verification.setErrorMessage(retryExpired
                ? errorMessage + " after retry window"
                : errorMessage);
        verification.setDetail(detail);
        if (!retryExpired) {
            verification.setVerifyAt(now.plusDays(1));
        }
        verification.setUpdatedAt(now);
    }

    private void markFailed(AnalysisVerificationEntity verification, String errorMessage) {
        verification.setStatus(STATUS_FAILED);
        verification.setErrorMessage(errorMessage);
        verification.setUpdatedAt(LocalDateTime.now());
    }

    public BacklogStats getBacklogStats() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime overdueBefore = now.minusDays(backlogOverdueDays);
        long pending = verificationMapper.selectCount(new LambdaQueryWrapper<AnalysisVerificationEntity>()
                .eq(AnalysisVerificationEntity::getStatus, STATUS_PENDING));
        long failed = verificationMapper.selectCount(new LambdaQueryWrapper<AnalysisVerificationEntity>()
                .eq(AnalysisVerificationEntity::getStatus, STATUS_FAILED));
        long overdue = verificationMapper.selectCount(new LambdaQueryWrapper<AnalysisVerificationEntity>()
                .in(AnalysisVerificationEntity::getStatus, List.of(STATUS_PENDING, STATUS_FAILED))
                .le(AnalysisVerificationEntity::getVerifyAt, overdueBefore));
        AnalysisVerificationEntity oldest = verificationMapper.selectOne(
                new LambdaQueryWrapper<AnalysisVerificationEntity>()
                        .in(AnalysisVerificationEntity::getStatus, List.of(STATUS_PENDING, STATUS_FAILED))
                        .orderByAsc(AnalysisVerificationEntity::getVerifyAt)
                        .last("LIMIT 1"));
        return new BacklogStats(pending, failed, overdue, oldest != null ? oldest.getVerifyAt() : null);
    }

    public AnalysisVerificationVO getBySessionId(Long userId, String sessionId) {
        AnalysisVerificationEntity entity = findBySessionId(userId, sessionId);
        return entity != null ? toVO(entity) : null;
    }

    private AnalysisVerificationEntity findBySessionId(Long userId, String sessionId) {
        return verificationMapper.selectOne(visibleVerifications(userId)
                .eq(AnalysisVerificationEntity::getSessionId, sessionId)
                .last("LIMIT 1"));
    }

    // 保留旧任务供审计，详情、补跑入口和统计只读取有明确方向的任务。
    private LambdaQueryWrapper<AnalysisVerificationEntity> visibleVerifications(Long userId) {
        return new LambdaQueryWrapper<AnalysisVerificationEntity>()
                .eq(AnalysisVerificationEntity::getUserId, userId)
                .inSql(AnalysisVerificationEntity::getVerdictId, """
                        SELECT id FROM analysis_verdict
                        WHERE extraction_status = 'SUCCESS' AND UPPER(stance) IN ('BULLISH', 'BEARISH', 'NEUTRAL')
                        """);
    }

    public Map<String, Object> getSessionResult(Long userId, String sessionId) {
        AnalysisVerdictEntity verdict = verdictMapper.selectOne(
                new LambdaQueryWrapper<AnalysisVerdictEntity>()
                        .eq(AnalysisVerdictEntity::getSessionId, sessionId)
                        .eq(AnalysisVerdictEntity::getUserId, userId)
                        .last("LIMIT 1"));
        AnalysisVerificationVO verification = getBySessionId(userId, sessionId);

        Map<String, Object> data = new HashMap<>();
        data.put("verdict", verdict != null ? toVerdictVO(verdict) : null);
        data.put("verification", verification);
        return data;
    }

    public AnalysisVerificationSummaryVO getSummary(Long userId, String stockCode, Long strategyId) {
        LambdaQueryWrapper<AnalysisVerificationEntity> wrapper = visibleVerifications(userId);
        if (stockCode != null && !stockCode.isBlank()) {
            wrapper.eq(AnalysisVerificationEntity::getStockCode, stockCode);
        }
        if (strategyId != null) {
            wrapper.apply("session_id IN (SELECT session_id FROM analysis_verdict WHERE strategy_id = {0})", strategyId);
        }

        List<AnalysisVerificationEntity> all = verificationMapper.selectList(wrapper);

        int total = all.size();
        long verified = all.stream().filter(v -> STATUS_VERIFIED.equals(v.getStatus())).count();
        List<AnalysisVerificationEntity> verifiedList = all.stream()
                .filter(v -> STATUS_VERIFIED.equals(v.getStatus()) && v.getDirectionHit() != null)
                .toList();

        long directionHits = verifiedList.stream().filter(v -> Boolean.TRUE.equals(v.getDirectionHit())).count();
        long targetHits = verifiedList.stream()
                .filter(v -> Boolean.TRUE.equals(v.getTargetHit())).count();
        long targetable = verifiedList.stream().filter(v -> v.getTargetHit() != null).count();

        BigDecimal avgReturn = verifiedList.stream()
                .map(AnalysisVerificationEntity::getReturnPct)
                .filter(r -> r != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (!verifiedList.isEmpty()) {
            avgReturn = avgReturn.divide(new BigDecimal(verifiedList.size()), 4, java.math.RoundingMode.HALF_UP);
        }

        BigDecimal avgScore = verifiedList.stream()
                .map(AnalysisVerificationEntity::getScore)
                .filter(s -> s != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (!verifiedList.isEmpty()) {
            avgScore = avgScore.divide(new BigDecimal(verifiedList.size()), 2, java.math.RoundingMode.HALF_UP);
        }

        return AnalysisVerificationSummaryVO.builder()
                .excessReturnSummary(AnalysisExcessReturnSummaryVO.fromVerifications(all))
                .total(total)
                .verified((int) verified)
                .directionHitRate(verifiedList.isEmpty() ? BigDecimal.ZERO :
                        BigDecimal.valueOf(directionHits).divide(new BigDecimal(verifiedList.size()), 4, java.math.RoundingMode.HALF_UP))
                .targetHitRate(targetable == 0 ? BigDecimal.ZERO :
                        BigDecimal.valueOf(targetHits).divide(new BigDecimal(targetable), 4, java.math.RoundingMode.HALF_UP))
                .avgReturnPct(avgReturn)
                .avgScore(avgScore)
                .build();
    }

    private AnalysisVerificationVO toVO(AnalysisVerificationEntity e) {
        return AnalysisVerificationVO.builder()
                .id(e.getId())
                .sessionId(e.getSessionId())
                .stockCode(e.getStockCode())
                .status(e.getStatus())
                .verifyAt(e.getVerifyAt())
                .verifiedAt(e.getVerifiedAt())
                .entryPrice(e.getEntryPrice())
                .closePrice(e.getClosePrice())
                .maxPrice(e.getMaxPrice())
                .minPrice(e.getMinPrice())
                .returnPct(e.getReturnPct())
                .benchmarkReturnPct(e.getBenchmarkReturnPct())
                .excessReturnPct(e.getExcessReturnPct())
                .returnComparison(AnalysisReturnComparisonVO.fromDetail(e.getDetail(), e.getStatus()))
                .directionHit(e.getDirectionHit())
                .targetHit(e.getTargetHit())
                .stopLossHit(e.getStopLossHit())
                .score(e.getScore())
                .errorMessage(e.getErrorMessage())
                .failureReason(AnalysisVerificationFailureReason.from(e.getErrorMessage()))
                .failureDiagnostics(AnalysisVerificationFailureDiagnosticsVO.fromDetail(e.getErrorMessage(), e.getDetail()))
                .build();
    }

    private AnalysisVerdictVO toVerdictVO(AnalysisVerdictEntity verdict) {
        return AnalysisVerdictVO.builder()
                .sessionId(verdict.getSessionId())
                .stockCode(verdict.getStockCode())
                .stockName(verdict.getStockName())
                .strategyId(verdict.getStrategyId())
                .analysisMode(verdict.getAnalysisMode())
                .stance(verdict.getStance())
                .action(verdict.getAction())
                .confidence(verdict.getConfidence())
                .horizonDays(verdict.getHorizonDays())
                .entryPrice(verdict.getEntryPrice())
                .targetPrice(verdict.getTargetPrice())
                .stopLossPrice(verdict.getStopLossPrice())
                .coreThesis(verdict.getCoreThesis())
                .riskPoints(verdict.getRiskPoints())
                .watchPoints(verdict.getWatchPoints())
                .extractionStatus(verdict.getExtractionStatus())
                .build();
    }

    private record BenchmarkReturn(BigDecimal returnPct, LocalDate startDate, LocalDate endDate,
                                   String source, String unavailableReason) { }

    private record KlineCacheKey(String stockCode, int lookbackDays) {}

    private record VerificationRunContext(
            Map<Long, AnalysisVerdictEntity> verdicts,
            Map<KlineCacheKey, KLineQueryResult> klineCache,
            VerificationRunControl control
    ) {
        private VerificationRunContext(Map<Long, AnalysisVerdictEntity> verdicts, VerificationRunControl control) {
            this(verdicts, new HashMap<>(), control);
        }
    }

    public record BacklogStats(
            long pendingCount,
            long failedCount,
            long overdueCount,
            LocalDateTime oldestVerifyAt
    ) {
        public Map<String, Object> toLogMap() {
            return Map.of(
                    "pendingCount", pendingCount,
                    "failedCount", failedCount,
                    "overdueCount", overdueCount,
                    "oldestVerifyAt", oldestVerifyAt != null ? oldestVerifyAt.toString() : ""
            );
        }
    }
}
