package com.agentinvest.analysis.verification;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.analysis.verification.vo.AnalysisQualityVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Map;
import org.springframework.transaction.support.TransactionCallback;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class AnalysisVerdictServiceTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            建议先观察 | NEUTRAL | false
            看多理由不足，暂不买入 | BULLISH | false
            <verdict_json>{bad json}</verdict_json> | BEARISH | false
            <verdict_json>{"action":"WATCH","entryPrice":94.77}</verdict_json> | NEUTRAL | false
            <verdict_json>{"stance":"UNKNOWN","action":"BUY","entryPrice":94.77}</verdict_json> | BULLISH | false
            <verdict_json>{"stance":"NEUTRAL","action":"WATCH","entryPrice":94.77}</verdict_json> | BULLISH | true
            """)
    void onlyExplicitPredictionsCanBeVerifiedOrRemembered(String output, String inferredStance, boolean explicit) {
        var verdicts = mock(AnalysisVerdictMapper.class);
        var verifications = mock(AnalysisVerificationMapper.class);
        var transaction = mock(TransactionTemplate.class);
        doAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(mock(TransactionStatus.class)))
                .when(transaction).execute(any());
        org.mockito.Mockito.when(verdicts.insert(any(AnalysisVerdictEntity.class))).thenReturn(1);
        var service = new AnalysisVerdictService(verdicts, verifications, new AnalysisQualityEvaluator(),
                new AnalysisVerdictExtractor(), new JudgeDecisionExtractor(), transaction);
        var context = AnalysisQualityEvaluatorTest.context();
        context.setSessionId("explicit-stance");
        context.setAgentOutputs(Map.of(AgentRole.PORTFOLIO_MANAGER, AgentOutput.builder()
                .fullOutput(output).stance(inferredStance).coreThesis("保留原文摘要").build()));

        boolean memoryEligible = service.captureVerdict(context);

        var captor = ArgumentCaptor.forClass(AnalysisVerdictEntity.class);
        verify(verdicts).insert(captor.capture());
        var verdict = captor.getValue();
        assertThat(verdict.getCoreThesis()).isEqualTo("保留原文摘要");
        assertThat(verdict.getEntryPrice()).isEqualByComparingTo("94.77");
        assertThat(memoryEligible).isEqualTo(explicit);
        if (explicit) {
            assertThat(verdict.getExtractionStatus()).isEqualTo("SUCCESS");
            assertThat(verdict.getStance()).isEqualTo("NEUTRAL");
            assertThat(verdict.getAction()).isEqualTo("WATCH");
            verify(verifications).insert(any(AnalysisVerificationEntity.class));
        } else {
            verifyNoInteractions(verifications);
            assertThat(verdict.getExtractionStatus()).isEqualTo("FAILED");
            assertThat(verdict.getExtractionError()).isNotBlank();
            assertThat(verdict.getStance()).isEqualTo("UNKNOWN");
            assertThat(verdict.getAction()).isNull();
            assertThat(verdict.getConfidence()).isNull();
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void conflictingOutputIsArchivedWithoutActionConfidenceOrVerificationTask(boolean explicit) {
        var verdicts = mock(AnalysisVerdictMapper.class);
        var verifications = mock(AnalysisVerificationMapper.class);
        var transaction = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        }).when(transaction).execute(any());
        org.mockito.Mockito.when(verdicts.insert(any(AnalysisVerdictEntity.class))).thenReturn(1);
        var service = new AnalysisVerdictService(verdicts, verifications, new AnalysisQualityEvaluator(),
                new AnalysisVerdictExtractor(), mock(JudgeDecisionExtractor.class), transaction);
        var context = AnalysisQualityEvaluatorTest.context();
        context.setSessionId("quality-test");
        String stanceField = explicit ? "\"stance\":\"BULLISH\"," : "";
        context.setAgentOutputs(Map.of(AgentRole.PORTFOLIO_MANAGER, AgentOutput.builder()
                .fullOutput("原文保留<verdict_json>{" + stanceField + "\"action\":\"BUY\",\"confidence\":95,\"entryPrice\":80}</verdict_json>")
                .build()));
        boolean memoryEligible = service.captureVerdict(context);
        var captor = ArgumentCaptor.forClass(AnalysisVerdictEntity.class);
        verify(verdicts).insert(captor.capture());
        assertThat(captor.getValue().getAction()).isNull();
        assertThat(captor.getValue().getConfidence()).isNull();
        assertThat(captor.getValue().getEntryPrice()).isEqualByComparingTo("94.77");
        assertThat(captor.getValue().getDataSnapshot()).containsEntry("quoteSource", "toolEvidence")
                .containsEntry("referencePriceBasis", "TOOL_QUOTE")
                .containsEntry("quoteEvidenceId", "RESEARCHER:quote-1").doesNotContainKey("quoteTime");
        var quality = AnalysisQualityVO.fromSnapshot(captor.getValue().getDataSnapshot());
        assertThat(quality.status()).isEqualTo("CONFLICT");
        assertThat(memoryEligible).isFalse();
        if (explicit) {
            assertThat(quality.modelAction()).isEqualTo("BUY");
            assertThat(quality.modelConfidence()).isEqualByComparingTo("95");
        } else {
            assertThat(captor.getValue().getExtractionStatus()).isEqualTo("FAILED");
            assertThat(quality.modelAction()).isNull();
            assertThat(quality.modelConfidence()).isNull();
        }
        verifyNoInteractions(verifications);
        assertThat(context.getAgentOutputs().get(AgentRole.PORTFOLIO_MANAGER).getFullOutput()).startsWith("原文保留");
    }
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "2026-01-05T10:30:00", "2026-01-05T16:00:00"})
    void freezesQuoteMetadataWithoutInferringCloseFromClock(String time) {
        var context = AnalysisQualityEvaluatorTest.context();
        context.setQuote(com.stock.crawler.model.StockQuote.builder().code("sz002594")
                .price(new java.math.BigDecimal("94.77")).source("test-provider")
                .time(time.isEmpty() ? null : java.time.LocalDateTime.parse(time)).build());
        var service = new AnalysisVerdictService(mock(AnalysisVerdictMapper.class), mock(AnalysisVerificationMapper.class),
                new AnalysisQualityEvaluator(), new AnalysisVerdictExtractor(), mock(JudgeDecisionExtractor.class),
                mock(TransactionTemplate.class));
        Map<String, Object> snapshot = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                service, "buildDataSnapshot", context, Map.of());
        assertThat(snapshot).containsEntry("quoteSource", "test-provider").containsEntry("referencePriceBasis", "LIVE_QUOTE");
        assertThat(snapshot.get("quoteTime")).isEqualTo(time.isEmpty() ? null : java.time.LocalDateTime.parse(time).toString());
    }

    @ParameterizedTest
    @CsvSource({"true,true,MATCHED,true", "false,true,INCOMPLETE,true", "true,false,INCOMPLETE,false"})
    void persistsQualityAndCreatesOnlyEvidenceBasedVerification(boolean rolesComplete, boolean hasEvidence,
                                                               String expectedStatus, boolean createsVerification) {
        var verdicts = mock(AnalysisVerdictMapper.class);
        var verifications = mock(AnalysisVerificationMapper.class);
        var transaction = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        }).when(transaction).execute(any());
        org.mockito.Mockito.when(verdicts.insert(any(AnalysisVerdictEntity.class))).thenReturn(1);
        var service = new AnalysisVerdictService(verdicts, verifications, new AnalysisQualityEvaluator(),
                new AnalysisVerdictExtractor(), mock(JudgeDecisionExtractor.class), transaction);
        var context = AnalysisQualityEvaluatorTest.context();
        context.setSessionId("quality-branches");
        if (!rolesComplete) {
            var theses = context.getCoreTheses();
            theses.remove(AgentRole.TECHNICAL_ANALYST);
            context.setCoreTheses(theses);
        }
        if (!hasEvidence) context.setToolEvidenceSnapshots(java.util.List.of());
        context.setAgentOutputs(Map.of(AgentRole.PORTFOLIO_MANAGER, AgentOutput.builder()
                .fullOutput("<verdict_json>{\"stance\":\"BULLISH\",\"action\":\"BUY\",\"confidence\":80,\"entryPrice\":94.77}</verdict_json>")
                .build()));
        boolean memoryEligible = service.captureVerdict(context);
        var captor = ArgumentCaptor.forClass(AnalysisVerdictEntity.class);
        verify(verdicts).insert(captor.capture());
        var entity = captor.getValue();
        assertThat(memoryEligible).isEqualTo("MATCHED".equals(expectedStatus));
        assertThat(AnalysisQualityVO.fromSnapshot(entity.getDataSnapshot()).status()).isEqualTo(expectedStatus);
        if ("MATCHED".equals(expectedStatus)) {
            assertThat(entity.getAction()).isEqualTo("BUY");
            assertThat(entity.getConfidence()).isEqualByComparingTo("80");
        } else {
            assertThat(entity.getAction()).isNull();
            assertThat(entity.getConfidence()).isNull();
        }
        if (createsVerification) {
            verify(verifications).insert(any(AnalysisVerificationEntity.class));
        } else {
            assertThat(entity.getEntryPrice()).isNull();
            verifyNoInteractions(verifications);
        }
    }
    @ParameterizedTest
    @CsvSource({"MATCHED,SUCCESS,true", "MATCHED,PARTIAL,false", "MATCHED,FAILED,false",
            "CONFLICT,SUCCESS,false", "INCOMPLETE,SUCCESS,false", "UNVERIFIED,SUCCESS,false"})
    void requiresBothSuccessfulExtractionAndMatchedQuality(String qualityStatus, String extractionStatus, boolean eligible) {
        var verdicts = mock(AnalysisVerdictMapper.class);
        var transaction = mock(TransactionTemplate.class);
        doAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(mock(TransactionStatus.class)))
                .when(transaction).execute(any());
        org.mockito.Mockito.when(verdicts.insert(any(AnalysisVerdictEntity.class))).thenReturn(1);
        var evaluator = mock(AnalysisQualityEvaluator.class);
        var extraction = VerdictExtractionResult.builder().status(extractionStatus).stance("NEUTRAL").build();
        var extractor = mock(AnalysisVerdictExtractor.class);
        org.mockito.Mockito.when(extractor.extract(any(), any())).thenReturn(extraction);
        var quality = new AnalysisQualityVO(qualityStatus, java.util.List.of(), java.util.List.of(), null, null,
                "MATCHED".equals(qualityStatus));
        org.mockito.Mockito.when(evaluator.evaluate(any(), any(), any())).thenReturn(quality);
        var service = new AnalysisVerdictService(verdicts, mock(AnalysisVerificationMapper.class), evaluator,
                extractor, mock(JudgeDecisionExtractor.class), transaction);
        assertThat(service.captureVerdict(AnalysisQualityEvaluatorTest.context())).isEqualTo(eligible);
        verify(verdicts).insert(any(AnalysisVerdictEntity.class));
    }

    @Test
    void existingVerdictDoesNotTriggerAutomaticMemoryBackfill() {
        var verdicts = mock(AnalysisVerdictMapper.class);
        org.mockito.Mockito.when(verdicts.selectCount(any())).thenReturn(1L);
        var transaction = mock(TransactionTemplate.class);
        var service = new AnalysisVerdictService(verdicts, mock(AnalysisVerificationMapper.class),
                new AnalysisQualityEvaluator(), new AnalysisVerdictExtractor(), mock(JudgeDecisionExtractor.class), transaction);
        assertThat(service.captureVerdict(AnalysisQualityEvaluatorTest.context())).isFalse();
        verifyNoInteractions(transaction);
    }

    @Test
    void transactionCommitFailureCannotReturnMemoryAdmission() {
        var verdicts = mock(AnalysisVerdictMapper.class);
        org.mockito.Mockito.when(verdicts.insert(any(AnalysisVerdictEntity.class))).thenReturn(1);
        var transactions = mock(org.springframework.transaction.PlatformTransactionManager.class);
        var status = mock(TransactionStatus.class);
        org.mockito.Mockito.when(transactions.getTransaction(any())).thenReturn(status);
        org.mockito.Mockito.doThrow(new IllegalStateException("commit failed")).when(transactions).commit(status);
        var service = new AnalysisVerdictService(verdicts, mock(AnalysisVerificationMapper.class),
                new AnalysisQualityEvaluator(), new AnalysisVerdictExtractor(), mock(JudgeDecisionExtractor.class),
                new TransactionTemplate(transactions));
        var context = AnalysisQualityEvaluatorTest.context();
        context.setAgentOutputs(Map.of(AgentRole.PORTFOLIO_MANAGER, AgentOutput.success(AgentRole.PORTFOLIO_MANAGER,
                "<verdict_json>{\"stance\":\"BULLISH\",\"action\":\"BUY\",\"confidence\":80,\"entryPrice\":94.77}</verdict_json>", "观点")));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.captureVerdict(context))
                .hasMessage("commit failed");
        verify(verdicts).insert(any(AnalysisVerdictEntity.class));
    }

}
