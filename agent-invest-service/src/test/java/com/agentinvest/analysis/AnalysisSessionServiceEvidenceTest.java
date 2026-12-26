package com.agentinvest.analysis;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.vo.AnalysisSessionVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnalysisSessionServiceEvidenceTest {

    @Test
    void historyExposesLegacyComparisonWithoutRewritingOriginalNumber() {
        var service = new AnalysisSessionService(event -> { }, null, null, null, java.time.Clock.systemUTC());
        var verification = com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity.builder()
                .status("VERIFIED").excessReturnPct(java.math.BigDecimal.TEN).build();
        com.agentinvest.analysis.vo.AnalysisSessionVO result = ReflectionTestUtils.invokeMethod(service, "toVO",
                new AnalysisSessionEntity(), new com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity(), verification);
        assertEquals(java.math.BigDecimal.TEN, result.getVerificationSummary().getExcessReturnPct());
        assertEquals("LEGACY_UNKNOWN", result.getVerificationSummary().getReturnComparison().getComparisonStatus());
    }

    @Test
    void historyExposesOnlyDiagnosticsForTheCurrentKlineFailure() {
        var service = new AnalysisSessionService(event -> { }, null, null, null, java.time.Clock.systemUTC());
        var verification = AnalysisVerificationEntity.builder()
                .status("PENDING")
                .errorMessage("kline query rate_limited")
                .detail(Map.of(
                        "klineQueryFailureSince", "2026-10-01T10:00:00",
                        "klineQueryFailure", Map.of(
                                "outcome", "rate_limited", "source", "BaiduKLine", "reason", "upstream_cooldown",
                                "latestFailureAt", "2026-10-02T10:00:00", "suggestedRetryAt", "2026-10-02T02:01:00Z")))
                .build();
        AnalysisSessionVO result = ReflectionTestUtils.invokeMethod(service, "toVO",
                new AnalysisSessionEntity(), new AnalysisVerdictEntity(), verification);
        var diagnostics = result.getVerificationSummary().getFailureDiagnostics();
        assertEquals("BaiduKLine", diagnostics.source());
        assertEquals("upstream_cooldown", diagnostics.reason());
        ZoneId legacyZone = ZoneId.systemDefault();
        assertEquals(LocalDateTime.parse("2026-10-01T10:00:00").atZone(legacyZone).toInstant(),
                diagnostics.firstFailureAt());
        assertEquals(LocalDateTime.parse("2026-10-02T10:00:00").atZone(legacyZone).toInstant(),
                diagnostics.latestFailureAt());
        assertEquals(Instant.parse("2026-10-02T02:01:00Z"), diagnostics.suggestedRetryAt());

        verification.setErrorMessage("insufficient kline data");
        result = ReflectionTestUtils.invokeMethod(service, "toVO",
                new AnalysisSessionEntity(), new AnalysisVerdictEntity(), verification);
        assertNull(result.getVerificationSummary().getFailureDiagnostics());
    }

    @Test
    void historyLinksOnlyTheSourceOfTheFrozenReferenceUsedByTheCheck() {
        var service = new AnalysisSessionService(event -> { }, null, null, null, java.time.Clock.systemUTC());
        var quality = Map.of("status", "MATCHED", "checks", List.of(Map.of(
                "field", "entryPrice", "evidenceId", "frozen-reference",
                "claimedValue", 10, "evidenceValue", 10, "status", "MATCH")));
        var verdict = AnalysisVerdictEntity.builder().entryPrice(BigDecimal.TEN).dataSnapshot(Map.of(
                "qualityCheck", quality, "quoteSource", "toolEvidence", "referencePriceBasis", "TOOL_QUOTE",
                "quoteEvidenceId", "RESEARCHER:quote-1", "quoteCapturedAt", "2026-11-10T10:01:00")).build();
        AnalysisSessionVO result = ReflectionTestUtils.invokeMethod(service, "toVO",
                new AnalysisSessionEntity(), verdict, null);
        assertEquals(new AnalysisSessionVO.ReferenceQuote("toolEvidence", null,
                "2026-11-10T10:01:00", "RESEARCHER:quote-1"), result.getVerificationSummary().getReferenceQuote());

        verdict.setEntryPrice(BigDecimal.ONE);
        result = ReflectionTestUtils.invokeMethod(service, "toVO", new AnalysisSessionEntity(), verdict, null);
        assertNull(result.getVerificationSummary().getReferenceQuote());

        verdict.setEntryPrice(BigDecimal.TEN);
        verdict.setDataSnapshot(Map.of("qualityCheck", quality,
                "quoteSource", "toolEvidence", "referencePriceBasis", "LIVE_QUOTE",
                "quoteTime", "2026-11-10T10:00:00"));
        result = ReflectionTestUtils.invokeMethod(service, "toVO", new AnalysisSessionEntity(), verdict, null);
        assertNull(result.getVerificationSummary().getReferenceQuote());

        verdict.setDataSnapshot(Map.of("qualityCheck", quality, "quoteSource", "Sina", "referencePriceBasis", "LIVE_QUOTE",
                "quoteTime", "2026-11-10T10:00:00"));
        result = ReflectionTestUtils.invokeMethod(service, "toVO", new AnalysisSessionEntity(), verdict, null);
        assertEquals(new AnalysisSessionVO.ReferenceQuote("Sina", "2026-11-10T10:00:00", null, null),
                result.getVerificationSummary().getReferenceQuote());
    }

    @Test
    void failedSessionPersistsEvidenceOutsideTheHistoryOutputsPayload() {
        AnalysisContext context = AnalysisContext.builder().sessionId("session-1").build();
        context.startToolEvidence(AgentRole.RESEARCHER, "call-1", "get_quote");
        context.recordToolEvidenceInput(AgentRole.RESEARCHER, "call-1", "get_quote", "{}");
        context.completeToolEvidence(AgentRole.RESEARCHER, "call-1", "get_quote", "{\"price\":10}", true);
        AnalysisSessionMapper mapper = mock(AnalysisSessionMapper.class);
        when(mapper.update(any(), any())).thenReturn(1);
        AnalysisSessionService service = new AnalysisSessionService(
                event -> { }, null, null, null, java.time.Clock.systemUTC());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);

        service.markFailed(context, "test failure");

        ArgumentCaptor<AnalysisSessionEntity> entityCaptor = ArgumentCaptor.forClass(AnalysisSessionEntity.class);
        verify(mapper).update(entityCaptor.capture(), any());
        assertEquals(1, entityCaptor.getValue().getToolEvidence().size());
        assertFalse(entityCaptor.getValue().getOutputs().containsKey("toolEvidence"));
    }
}
