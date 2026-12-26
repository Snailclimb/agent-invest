package com.agentinvest.analysis.verification;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.QuoteEvidenceFacts;
import com.agentinvest.agent.core.model.ToolEvidenceSnapshot;
import com.agentinvest.analysis.verification.vo.AnalysisQualityVO;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.StockQuote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisQualityEvaluatorTest {
    private final AnalysisQualityEvaluator evaluator = new AnalysisQualityEvaluator();

    static AnalysisContext context() {
        return AnalysisContext.builder().stockCode("sz002594")
                .coreTheses(new java.util.HashMap<>(Map.of(AgentRole.RESEARCHER, "研究", AgentRole.TECHNICAL_ANALYST, "技术", AgentRole.SENTIMENT_ANALYST, "舆情")))
                .toolEvidenceSnapshots(List.of(snapshot("sz002594"))).build();
    }

    static ToolEvidenceSnapshot snapshot(String code) {
        return ToolEvidenceSnapshot.builder().roleCode("RESEARCHER").toolCallId("quote-1")
                .toolName("get_stock_quote").status("SUCCESS")
                .output("## 股票行情\n- **股票**: 比亚迪（" + code + "）\n- **最新价**: 94.77 元\n- **涨跌幅**: +2.30%\n- **市盈率(PE)**: 20.00\n")
                .build();
    }

    static VerdictExtractionResult verdict() {
        return VerdictExtractionResult.builder().status("SUCCESS").stance("BULLISH").action("BUY")
                .confidence(new BigDecimal("80")).entryPrice(new BigDecimal("94.77"))
                .quoteFacts(List.of(Map.of("field", "pe", "value", 20, "evidenceId", "RESEARCHER:quote-1"))).build();
    }

    @Test
    void checksExplicitFieldsWithUnitsAndKeepsPredictionsOutsideScope() {
        var verdict = verdict();
        verdict.setTargetPrice(new BigDecimal("200"));
        verdict.setQuoteFacts(List.of(Map.of("field", "changePercent", "value", 2.3, "evidenceId", "RESEARCHER:quote-1")));
        var quality = evaluator.evaluate(context(), verdict, evaluator.referencePrice(context()));
        assertThat(quality.status()).isEqualTo("MATCHED");
        assertThat(quality.structuredActionAccepted()).isTrue();
        assertThat(quality.checks()).hasSize(2);
    }

    @Test
    void detectsInventedPeAndReferencePrice() {
        var verdict = verdict();
        verdict.setEntryPrice(new BigDecimal("80"));
        verdict.setQuoteFacts(List.of(Map.of("field", "pe", "value", 200, "evidenceId", "RESEARCHER:quote-1")));
        var quality = evaluator.evaluate(context(), verdict, evaluator.referencePrice(context()));
        assertThat(quality.status()).isEqualTo("CONFLICT");
        assertThat(quality.checks()).allMatch(check -> "MISMATCH".equals(check.status()));
        assertThat(quality.structuredActionAccepted()).isFalse();
    }

    @Test
    void incompleteRoleNeverGetsAcceptedEvenWhenNumbersMatch() {
        var context = context();
        var theses = context.getCoreTheses();
        theses.remove(AgentRole.TECHNICAL_ANALYST);
        context.setCoreTheses(theses);
        var quality = evaluator.evaluate(context, verdict(), evaluator.referencePrice(context));
        assertThat(quality.status()).isEqualTo("INCOMPLETE");
        assertThat(quality.missingRoles()).containsExactly("TECHNICAL_ANALYST");
        assertThat(quality.structuredActionAccepted()).isFalse();
    }

    @Test
    void unsupportedFieldsAndMissingCitationNeverCountAsMatches() {
        var verdict = verdict();
        verdict.setQuoteFacts(List.of(Map.of("field", "targetPrice", "value", 100, "evidenceId", "RESEARCHER:quote-1"),
                Map.of("field", "pe", "value", 20, "evidenceId", "invented"), "bad"));
        assertThat(evaluator.evaluate(context(), verdict, null).checks()).allMatch(check -> "UNSUPPORTED".equals(check.status()));
    }

    @Test
    void emptyClaimsDoNotCreateVacuousSuccess() {
        var verdict = verdict();
        verdict.setEntryPrice(null);
        verdict.setQuoteFacts(List.of());
        assertThat(evaluator.evaluate(context(), verdict, null).status()).isEqualTo("UNVERIFIED");
    }

    @Test
    void partialExtractionIsNotFullyValidated() {
        var verdict = verdict();
        verdict.setStatus("PARTIAL");
        assertThat(evaluator.evaluate(context(), verdict, evaluator.referencePrice(context())).status()).isEqualTo("INCOMPLETE");
    }

    @Test
    void rejectsOtherStockFailedAndTruncatedEvidence() {
        var context = context();
        context.setToolEvidenceSnapshots(List.of(snapshot("sh600519")));
        assertThat(evaluator.referencePrice(context)).isNull();
        var snapshot = snapshot("002594");
        context.setToolEvidenceSnapshots(List.of(snapshot));
        assertThat(evaluator.referencePrice(context)).isEqualByComparingTo("94.77");
        snapshot.setStatus("FAILED");
        context.setToolEvidenceSnapshots(List.of(snapshot));
        assertThat(evaluator.referencePrice(context)).isNull();
        snapshot.setStatus("SUCCESS");
        snapshot.setOutputTruncated(true);
        context.setToolEvidenceSnapshots(List.of(snapshot));
        assertThat(evaluator.referencePrice(context)).isNull();
    }

    @Test
    void referenceNeverFallsBackToModelOrDifferentStock() {
        var context = AnalysisContext.builder().stockCode("sz002594")
                .quote(StockQuote.builder().code("sh600519").price(BigDecimal.TEN).build()).build();
        assertThat(evaluator.referencePrice(context)).isNull();
    }

    @Test
    void readsJsonEncodedToolTextAndPreservesPercentagePoints() throws Exception {
        var context = context();
        var snapshot = context.getToolEvidenceSnapshots().getFirst();
        snapshot.setOutput(new ObjectMapper().writeValueAsString(snapshot.getOutput()));
        context.setToolEvidenceSnapshots(List.of(snapshot));
        assertThat(QuoteEvidenceFacts.collect(context).getFirst().values().get("changePercent")).isEqualByComparingTo("2.30");
    }

    @Test
    void persistedQualityRoundTripsAndLegacyRecordsRemainUnverified() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var quality = evaluator.evaluate(context(), verdict(), evaluator.referencePrice(context()));
        Map<String, Object> snapshot = mapper.readValue(mapper.writeValueAsString(Map.of("qualityCheck", quality)), new TypeReference<>() {});
        assertThat(AnalysisQualityVO.fromSnapshot(snapshot)).usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(quality);
        assertThat(AnalysisQualityVO.fromSnapshot(Map.of()).status()).isEqualTo("UNVERIFIED");
        assertThat(AnalysisQualityVO.fromSnapshot(Map.of("qualityCheck", "bad")).structuredActionAccepted()).isFalse();
    }
    @Test
    void frozenSameStockQuoteTakesPriorityOverToolPrice() {
        var context = context();
        context.setQuote(StockQuote.builder().code("002594").price(new BigDecimal("95.01")).build());
        assertThat(evaluator.referencePrice(context)).isEqualByComparingTo("95.01");
    }
}
