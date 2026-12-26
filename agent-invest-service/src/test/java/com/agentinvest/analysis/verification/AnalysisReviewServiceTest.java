package com.agentinvest.analysis.verification;

import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.agent.core.model.debate.DebaterResult;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.analysis.verification.vo.AnalysisReviewDebaterPerformanceVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewPerformanceVO;
import com.agentinvest.analysis.verification.vo.AnalysisReviewVO;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.strategy.StrategyService;
import com.agentinvest.strategy.entity.Strategy;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.conditions.SharedString;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnalysisReviewServiceTest {

    @BeforeAll
    static void initializeTableMetadata() {
        // 纯 Mockito 测试不启动 MyBatis，显式注册 Lambda 条件所需的实体元数据。
        for (Class<?> entityType : List.of(AnalysisVerdictEntity.class, AnalysisVerificationEntity.class,
                AnalysisSessionEntity.class, Strategy.class)) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), "AnalysisReviewServiceTest"),
                    entityType);
        }
    }

    @Test
    void getReview_limitsHistoryAndNormalizesDescendingRowsForTimeline() {
        AnalysisVerdictMapper verdictMapper = mock(AnalysisVerdictMapper.class);
        AnalysisVerificationMapper verificationMapper = mock(AnalysisVerificationMapper.class);
        MarketDataService marketDataService = mock(MarketDataService.class);
        StrategyService strategyService = mock(StrategyService.class);
        AnalysisSessionMapper sessionMapper = mock(AnalysisSessionMapper.class);
        AnalysisReviewService service = new AnalysisReviewService(
                verdictMapper, verificationMapper, marketDataService, strategyService, sessionMapper);
        LocalDateTime baseTime = LocalDateTime.of(2026, 1, 5, 9, 30);
        AnalysisVerdictEntity older = verdict("older", 7L, "PIPELINE", baseTime);
        older.setStance("BULLISH");
        AnalysisVerdictEntity newer = verdict("newer", 7L, "PIPELINE", baseTime.plusDays(1));
        newer.setStance("BEARISH");
        when(verdictMapper.selectList(any())).thenReturn(List.of(newer, older));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                AnalysisVerificationEntity.builder().sessionId("older").status("VERIFIED")
                        .returnPct(BigDecimal.TEN).excessReturnPct(new BigDecimal("18")).build()));
        when(strategyService.listByIds(anyCollection())).thenReturn(List.of());
        when(sessionMapper.selectList(any())).thenReturn(List.of());
        when(marketDataService.getKLineData(eq("sh600519"), eq("day"), anyInt())).thenReturn(List.of());

        AnalysisReviewVO review = service.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                7L, "sh600519", null, null, null, null, null, 60));

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalysisVerdictEntity>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(verdictMapper).selectList(captor.capture());
        SharedString lastSql = (SharedString) ReflectionTestUtils.getField(captor.getValue(), "lastSql");
        assertNotNull(lastSql);
        assertEquals(" LIMIT 500", lastSql.getStringValue());
        assertEquals("older", review.getEvents().getFirst().getSessionId());
        assertEquals("BEARISH", review.getSummary().getLatestStance());
        assertEquals("LEGACY_UNKNOWN", review.getEvents().getFirst().getReturnComparison().getComparisonStatus());
        assertEquals(new BigDecimal("18"), review.getEvents().getFirst().getExcessReturnPct());
        assertEquals(1, review.getSummary().getExcessReturnSummary().legacyCount());
        org.junit.jupiter.api.Assertions.assertNull(review.getSummary().getExcessReturnSummary().avgExcessReturnPct());
    }

    @Test
    void getReview_appliesVerificationStatusBeforeHistoryLimit() {
        AnalysisReviewService service = new AnalysisReviewService(
                mock(AnalysisVerdictMapper.class),
                mock(AnalysisVerificationMapper.class),
                mock(MarketDataService.class),
                mock(StrategyService.class),
                mock(AnalysisSessionMapper.class));
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalysisVerdictEntity> wrapper =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();

        ReflectionTestUtils.invokeMethod(service, "applyVerificationStatusFilter", wrapper, "VERIFIED");
        String sqlSegment = wrapper.last("LIMIT 500").getCustomSqlSegment();

        assertTrue(sqlSegment.contains("EXISTS"));
        assertTrue(sqlSegment.contains("analysis_verification"));
        assertTrue(sqlSegment.indexOf("analysis_verification") < sqlSegment.indexOf("LIMIT 500"));
    }

    @Test
    void getReview_treatsVerdictsWithoutVerificationAsPendingBeforeHistoryLimit() {
        AnalysisReviewService service = new AnalysisReviewService(
                mock(AnalysisVerdictMapper.class),
                mock(AnalysisVerificationMapper.class),
                mock(MarketDataService.class),
                mock(StrategyService.class),
                mock(AnalysisSessionMapper.class));
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AnalysisVerdictEntity> wrapper =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();

        ReflectionTestUtils.invokeMethod(service, "applyVerificationStatusFilter", wrapper, "pending");

        assertTrue(wrapper.getCustomSqlSegment().contains("NOT EXISTS"));
    }

    @Test
    void debaterNeutralHit_usesConfiguredVerificationThreshold() {
        AnalysisReviewService service = new AnalysisReviewService(
                mock(AnalysisVerdictMapper.class),
                mock(AnalysisVerificationMapper.class),
                mock(MarketDataService.class),
                mock(StrategyService.class),
                mock(AnalysisSessionMapper.class));
        ReflectionTestUtils.setField(service, "neutralThresholdPct", 5);

        Boolean hit = ReflectionTestUtils.invokeMethod(
                service, "isDebaterDirectionHit", "NEUTRAL", new BigDecimal("4.0000"));

        assertTrue(Boolean.TRUE.equals(hit));
    }

    @Test
    void getReview_excludesFailedExtractionsFromAggregatesButKeepsEvent() {
        AnalysisVerdictMapper verdictMapper = mock(AnalysisVerdictMapper.class);
        AnalysisVerificationMapper verificationMapper = mock(AnalysisVerificationMapper.class);
        MarketDataService marketDataService = mock(MarketDataService.class);
        StrategyService strategyService = mock(StrategyService.class);
        AnalysisSessionMapper sessionMapper = mock(AnalysisSessionMapper.class);
        AnalysisReviewService service = new AnalysisReviewService(
                verdictMapper, verificationMapper, marketDataService, strategyService, sessionMapper);
        LocalDateTime baseTime = LocalDateTime.of(2026, 1, 5, 9, 30);
        AnalysisVerdictEntity valid = verdict("valid", 7L, "PIPELINE", baseTime);
        AnalysisVerdictEntity failed = verdict("failed", 7L, "PIPELINE", baseTime.plusHours(1));
        failed.setExtractionStatus(VerdictExtractionResult.STATUS_FAILED);
        failed.setExtractionError("failed extraction");
        AnalysisVerdictEntity partial = verdict("partial", 7L, "PIPELINE", baseTime.plusHours(2));
        partial.setExtractionStatus(VerdictExtractionResult.STATUS_PARTIAL);
        partial.setStance("NEUTRAL");
        when(verdictMapper.selectList(any())).thenReturn(List.of(valid, failed, partial));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                verification("valid", true, "10.0000", "80.00"),
                verification("failed", false, "-10.0000", "0.00"),
                verification("partial", true, "0.0000", "80.00")));
        when(strategyService.listByIds(anyCollection())).thenReturn(List.of(
                Strategy.builder().id(7L).name("趋势策略").build()));
        when(sessionMapper.selectList(any())).thenReturn(List.of());
        when(marketDataService.getKLineData(eq("sh600519"), eq("day"), anyInt())).thenReturn(List.of());

        AnalysisReviewVO review = service.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                7L, "sh600519", null, null, null, null, null, 60));

        assertEquals(3, review.getEvents().size());
        assertEquals(1, review.getSummary().getAnalysisCount());
        assertEquals(Boolean.TRUE, review.getEvents().getFirst().getDirectionHit());
        assertNull(review.getEvents().get(1).getDirectionHit());
        assertNull(review.getEvents().get(2).getScore());
        assertEquals(new BigDecimal("1.0000"), review.getSummary().getDirectionHitRate());
        assertEquals(VerdictExtractionResult.STATUS_FAILED, review.getEvents().get(1).getExtractionStatus());
        assertEquals("failed extraction", review.getEvents().get(1).getExtractionError());
    }

    @Test
    void getReview_buildsStrategyAndAnalysisModeSummaries() {
        AnalysisVerdictMapper verdictMapper = mock(AnalysisVerdictMapper.class);
        AnalysisVerificationMapper verificationMapper = mock(AnalysisVerificationMapper.class);
        MarketDataService marketDataService = mock(MarketDataService.class);
        StrategyService strategyService = mock(StrategyService.class);
        AnalysisSessionMapper sessionMapper = mock(AnalysisSessionMapper.class);
        AnalysisReviewService service = new AnalysisReviewService(
                verdictMapper, verificationMapper, marketDataService, strategyService, sessionMapper);
        LocalDateTime baseTime = LocalDateTime.of(2026, 1, 5, 9, 30);

        when(verdictMapper.selectList(any())).thenReturn(List.of(
                verdict("s1", 7L, "PIPELINE", baseTime),
                verdict("s2", 7L, "DEBATE", baseTime.plusHours(1))));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                verification("s1", true, "10.0000", "80.00"),
                verification("s2", false, "-3.0000", "40.00")));
        when(strategyService.listByIds(anyCollection())).thenReturn(List.of(
                Strategy.builder().id(7L).name("趋势策略").build()));
        when(sessionMapper.selectList(any())).thenReturn(List.of());
        when(marketDataService.getKLineData(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(List.of());

        AnalysisReviewVO review = service.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                7L, "sh600519", null, null, null, null, null, 60));

        assertEquals(2, review.getSummary().getAnalysisCount());
        assertEquals(1, review.getStrategySummaries().size());
        AnalysisReviewPerformanceVO strategy = review.getStrategySummaries().getFirst();
        assertEquals("趋势策略", strategy.getLabel());
        assertEquals(2, strategy.getAnalysisCount());
        assertEquals(2, strategy.getVerifiedCount());
        assertEquals(new BigDecimal("0.5000"), strategy.getDirectionHitRate());
        assertEquals(new BigDecimal("3.5000"), strategy.getAvgReturnPct());
        assertEquals(new BigDecimal("60.00"), strategy.getAvgScore());

        assertEquals(2, review.getAnalysisModeSummaries().size());
        assertEquals("PIPELINE", review.getAnalysisModeSummaries().get(0).getKey());
        assertEquals("DEBATE", review.getAnalysisModeSummaries().get(1).getKey());
    }

    @Test
    void getReview_buildsJudgeEvidenceAndDebaterSummaries() {
        AnalysisVerdictMapper verdictMapper = mock(AnalysisVerdictMapper.class);
        AnalysisVerificationMapper verificationMapper = mock(AnalysisVerificationMapper.class);
        MarketDataService marketDataService = mock(MarketDataService.class);
        StrategyService strategyService = mock(StrategyService.class);
        AnalysisSessionMapper sessionMapper = mock(AnalysisSessionMapper.class);
        AnalysisReviewService service = new AnalysisReviewService(
                verdictMapper, verificationMapper, marketDataService, strategyService, sessionMapper);
        LocalDateTime baseTime = LocalDateTime.of(2026, 1, 5, 9, 30);
        AnalysisVerdictEntity verdict = verdict("s-debate", 7L, "DEBATE", baseTime);
        verdict.setDataSnapshot(dataSnapshot());

        when(verdictMapper.selectList(any())).thenReturn(List.of(verdict));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                verification("s-debate", true, "8.0000", "88.00")));
        when(strategyService.listByIds(anyCollection())).thenReturn(List.of(
                Strategy.builder().id(7L).name("辩论策略").build()));
        when(sessionMapper.selectList(any())).thenReturn(List.of(AnalysisSessionEntity.builder()
                .id("s-debate")
                .analysisMode("DEBATE")
                .debateHistory(List.of(DebateRound.builder()
                        .roundNumber(1)
                        .results(List.of(
                                DebaterResult.builder()
                                        .debaterId("DEBATER_1")
                                        .providerId("deepseek")
                                        .providerLabel("DeepSeek")
                                        .modelName("deepseek-chat")
                                        .stance("BULLISH")
                                        .confidence(0.8D)
                                        .coreArgument("看多")
                                        .build(),
                                DebaterResult.builder()
                                        .debaterId("DEBATER_2")
                                        .providerId("glm")
                                        .providerLabel("GLM")
                                        .modelName("glm-4.5")
                                        .stance("BEARISH")
                                        .confidence(0.6D)
                                        .coreArgument("看空")
                                        .build()))
                        .build()))
                .build()));
        when(marketDataService.getKLineData(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(List.of());

        AnalysisReviewVO review = service.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                7L, "sh600519", null, null, null, null, null, 60));

        assertEquals(1, review.getEvents().size());
        assertEquals("DEBATE", review.getEvents().getFirst().getAnalysisMode());
        assertEquals(List.of("DEBATER_1"), review.getEvents().getFirst().getJudgeDecision().get("adoptedDebaters"));
        assertNotNull(review.getEvents().getFirst().getEvidenceCoverage());
        assertEquals("2026-01-01", review.getEvents().getFirst().getEvidenceCoverage().getKlineStartDate());

        assertEquals(2, review.getDebateSummaries().size());
        AnalysisReviewDebaterPerformanceVO first = review.getDebateSummaries().stream()
                .filter(row -> "DEBATER_1".equals(row.getDebaterId()))
                .findFirst()
                .orElseThrow();
        assertEquals("deepseek", first.getProviderId());
        assertEquals("DeepSeek", first.getProviderLabel());
        assertEquals("deepseek-chat", first.getModelName());
        assertEquals(1, first.getAdoptedCount());
        assertEquals(1, first.getVerifiedCount());
        assertEquals(new BigDecimal("1.0000"), first.getDirectionHitRate());
        assertEquals(new BigDecimal("8.0000"), first.getAvgReturnPct());
    }

    @Test
    void getReview_keepsDebaterStatsSeparateByProviderAndModel() {
        AnalysisVerdictMapper verdictMapper = mock(AnalysisVerdictMapper.class);
        AnalysisVerificationMapper verificationMapper = mock(AnalysisVerificationMapper.class);
        MarketDataService marketDataService = mock(MarketDataService.class);
        StrategyService strategyService = mock(StrategyService.class);
        AnalysisSessionMapper sessionMapper = mock(AnalysisSessionMapper.class);
        AnalysisReviewService service = new AnalysisReviewService(
                verdictMapper, verificationMapper, marketDataService, strategyService, sessionMapper);
        LocalDateTime baseTime = LocalDateTime.of(2026, 1, 5, 9, 30);

        when(verdictMapper.selectList(any())).thenReturn(List.of(
                verdict("s-deepseek", 7L, "DEBATE", baseTime),
                verdict("s-glm", 7L, "DEBATE", baseTime.plusHours(1))));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                verification("s-deepseek", true, "5.0000", "80.00"),
                verification("s-glm", false, "-2.0000", "30.00")));
        when(strategyService.listByIds(anyCollection())).thenReturn(List.of(
                Strategy.builder().id(7L).name("辩论策略").build()));
        when(sessionMapper.selectList(any())).thenReturn(List.of(
                debateSession("s-deepseek", "deepseek", "DeepSeek", "deepseek-chat"),
                debateSession("s-glm", "glm", "GLM", "glm-4.5")));
        when(marketDataService.getKLineData(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(List.of());

        AnalysisReviewVO review = service.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                7L, "sh600519", null, null, null, null, null, 60));

        assertEquals(2, review.getDebateSummaries().size());
        assertEquals(1, review.getDebateSummaries().stream()
                .filter(row -> "deepseek".equals(row.getProviderId())
                        && "deepseek-chat".equals(row.getModelName()))
                .count());
        assertEquals(1, review.getDebateSummaries().stream()
                .filter(row -> "glm".equals(row.getProviderId())
                        && "glm-4.5".equals(row.getModelName()))
                .count());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void getReview_acceptsJsonbMapDebateHistoryFromDatabase() {
        AnalysisVerdictMapper verdictMapper = mock(AnalysisVerdictMapper.class);
        AnalysisVerificationMapper verificationMapper = mock(AnalysisVerificationMapper.class);
        MarketDataService marketDataService = mock(MarketDataService.class);
        StrategyService strategyService = mock(StrategyService.class);
        AnalysisSessionMapper sessionMapper = mock(AnalysisSessionMapper.class);
        AnalysisReviewService service = new AnalysisReviewService(
                verdictMapper, verificationMapper, marketDataService, strategyService, sessionMapper);
        LocalDateTime baseTime = LocalDateTime.of(2026, 1, 5, 9, 30);

        when(verdictMapper.selectList(any())).thenReturn(List.of(
                verdict("s-jsonb", 7L, "DEBATE", baseTime)));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                verification("s-jsonb", true, "5.0000", "80.00")));
        when(strategyService.listByIds(anyCollection())).thenReturn(List.of(
                Strategy.builder().id(7L).name("辩论策略").build()));
        Map<String, Object> debater = new LinkedHashMap<>();
        debater.put("debaterId", "DEBATER_1");
        debater.put("providerId", "deepseek");
        debater.put("providerLabel", "DeepSeek");
        debater.put("modelName", "deepseek-chat");
        debater.put("stance", "BULLISH");
        debater.put("confidence", 0.8D);
        Map<String, Object> round = new LinkedHashMap<>();
        round.put("roundNumber", 1);
        round.put("results", List.of(debater));
        when(sessionMapper.selectList(any())).thenReturn(List.of(AnalysisSessionEntity.builder()
                .id("s-jsonb")
                .analysisMode("DEBATE")
                .debateHistory((List) List.of(round))
                .build()));
        when(marketDataService.getKLineData(eq("sh600519"), eq("day"), anyInt()))
                .thenReturn(List.of());

        AnalysisReviewVO review = service.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                7L, "sh600519", null, null, null, null, null, 60));

        assertEquals(1, review.getDebateSummaries().size());
        AnalysisReviewDebaterPerformanceVO row = review.getDebateSummaries().getFirst();
        assertEquals("DEBATER_1", row.getDebaterId());
        assertEquals("deepseek", row.getProviderId());
        assertEquals("deepseek-chat", row.getModelName());
        assertEquals(new BigDecimal("1.0000"), row.getDirectionHitRate());
    }

    private AnalysisVerdictEntity verdict(String sessionId, Long strategyId, String mode, LocalDateTime createdAt) {
        return AnalysisVerdictEntity.builder()
                .sessionId(sessionId)
                .userId(7L)
                .stockCode("sh600519")
                .stockName("贵州茅台")
                .strategyId(strategyId)
                .analysisMode(mode)
                .extractionStatus("SUCCESS").stance("BULLISH")
                .action("WATCH")
                .confidence(new BigDecimal("70"))
                .createdAt(createdAt)
                .build();
    }

    private AnalysisVerificationEntity verification(
            String sessionId, boolean directionHit, String returnPct, String score) {
        return AnalysisVerificationEntity.builder()
                .sessionId(sessionId)
                .status("VERIFIED")
                .directionHit(directionHit)
                .returnPct(new BigDecimal(returnPct))
                .score(new BigDecimal(score))
                .build();
    }

    private AnalysisSessionEntity debateSession(
            String sessionId,
            String providerId,
            String providerLabel,
            String modelName) {
        return AnalysisSessionEntity.builder()
                .id(sessionId)
                .analysisMode("DEBATE")
                .debateHistory(List.of(DebateRound.builder()
                        .roundNumber(1)
                        .results(List.of(DebaterResult.builder()
                                .debaterId("DEBATER_1")
                                .providerId(providerId)
                                .providerLabel(providerLabel)
                                .modelName(modelName)
                                .stance("BULLISH")
                                .confidence(0.8D)
                                .coreArgument("看多")
                                .build()))
                        .build()))
                .build();
    }

    private Map<String, Object> dataSnapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("judgeDecision", Map.of(
                "adoptedDebaters", List.of("DEBATER_1"),
                "rejectedDebaters", List.of("DEBATER_2"),
                "coreDisagreements", List.of("趋势延续性"),
                "rationale", "采纳趋势更强的一侧"));
        snapshot.put("evidenceCoverage", Map.of(
                "snapshotAt", "2026-01-05T09:30:00",
                "quoteTime", "2026-01-05T09:30:00",
                "klineStartDate", "2026-01-01",
                "klineEndDate", "2026-01-05",
                "klineCount", 5,
                "researchFreshnessLevel", "HIGH"));
        return snapshot;
    }
}
