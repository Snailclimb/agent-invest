package com.agentinvest.analysis.verification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class AnalysisVerdictExtractorTest {

    private final AnalysisVerdictExtractor extractor = new AnalysisVerdictExtractor();

    @Test
    void extract_success_withFullJson() {
        String output = """
                some analysis text
                <verdict_json>
                {"stance":"BULLISH","action":"BUY","confidence":75,"horizonDays":5,\
                "entryPrice":12.34,"targetPrice":15.0,"stopLossPrice":11.0,\
                "riskPoints":["risk1"],"watchPoints":["watch1"]}
                </verdict_json>""";

        VerdictExtractionResult result = extractor.extract(output, "BEARISH", "test thesis");

        assertEquals("SUCCESS", result.getStatus());
        assertEquals("BULLISH", result.getStance());
        assertEquals("BUY", result.getAction());
        assertEquals(new BigDecimal("75"), result.getConfidence());
        assertEquals(5, result.getHorizonDays());
        assertEquals(new BigDecimal("12.34"), result.getEntryPrice());
        assertEquals(new BigDecimal("15.0"), result.getTargetPrice());
        assertEquals(new BigDecimal("11.0"), result.getStopLossPrice());
        assertEquals(1, result.getRiskPoints().size());
        assertEquals(1, result.getWatchPoints().size());
    }

    @Test
    void extract_partial_whenNoVerdictTag() {
        String output = "plain text without verdict json tag";

        VerdictExtractionResult result = extractor.extract(output, "BULLISH", "fallback thesis");

        assertEquals("PARTIAL", result.getStatus());
        assertEquals("BULLISH", result.getStance());
        assertEquals("fallback thesis", result.getCoreThesis());
    }

    @Test
    void extract_failed_whenNoVerdictTagAndNoValidFallbackStance() {
        VerdictExtractionResult result = extractor.extract("plain text", null, "thesis");

        assertEquals("FAILED", result.getStatus());
    }

    @Test
    void extract_partial_whenInvalidJson() {
        String output = "<verdict_json>{invalid json}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, "BEARISH", "thesis");

        assertEquals("PARTIAL", result.getStatus());
        assertEquals("BEARISH", result.getStance());
    }

    @Test
    void extract_failed_whenEmptyOutput() {
        VerdictExtractionResult result = extractor.extract(null, null, null);

        assertEquals("FAILED", result.getStatus());
        assertEquals("UNKNOWN", result.getStance());
        assertNull(result.getAction());
        assertNull(result.getConfidence());
    }

    @Test
    void extract_defaultsForMissingFields() {
        String output = "<verdict_json>{\"stance\":\"NEUTRAL\"}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, null, null);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals("NEUTRAL", result.getStance());
        assertNull(result.getAction());
        assertEquals(new BigDecimal("50"), result.getConfidence());
        assertEquals(5, result.getHorizonDays());
    }

    @Test
    void extract_clampsConfidenceAndHorizonDays() {
        String output = "<verdict_json>{\"stance\":\"BULLISH\",\"confidence\":150,\"horizonDays\":50}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, null, null);

        assertEquals(new BigDecimal("100"), result.getConfidence());
        assertEquals(20, result.getHorizonDays());
    }

    @Test
    void extract_normalizesFractionalConfidenceToPercent() {
        String output = "<verdict_json>{\"stance\":\"BULLISH\",\"confidence\":0.60}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, null, null);

        assertEquals(0, new BigDecimal("60").compareTo(result.getConfidence()));
    }

    @Test
    void extract_normalizesCompoundStanceAliases() {
        String output = "<verdict_json>{\"stance\":\"NEUTRAL_BULLISH\"}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, "NEUTRAL", null);

        assertEquals("BULLISH", result.getStance());
    }

    @Test
    void extract_truncatesLongPoints() {
        StringBuilder points = new StringBuilder("[");
        for (int i = 0; i < 15; i++) {
            if (i > 0) points.append(",");
            points.append("\"").append("x".repeat(250)).append("\"");
        }
        points.append("]");

        String output = "<verdict_json>{\"stance\":\"BULLISH\",\"riskPoints\":" + points + "}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, null, null);

        assertEquals(10, result.getRiskPoints().size());
        assertEquals(200, result.getRiskPoints().get(0).length());
    }

    @Test
    void extract_invalidStance_usesFallback() {
        String output = "<verdict_json>{\"stance\":\"UNKNOWN\"}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, "BEARISH", "thesis");

        assertEquals("SUCCESS", result.getStatus());
        assertEquals("BEARISH", result.getStance());
    }

    @Test
    void extractVerdictJson_returnsNullWhenNoTags() {
        assertNull(extractor.extractVerdictJson("no tags here"));
    }

    @Test
    void extractVerdictJson_extractsCorrectly() {
        String json = extractor.extractVerdictJson("before<verdict_json>{\"a\":1}</verdict_json>after");
        assertEquals("{\"a\":1}", json);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "bullish-watch.md",
            "neutral-string-fields.md",
            "bearish-invalid-action.md"
    })
    void extract_success_withRealisticPortfolioManagerFixtures(String fixtureName) throws Exception {
        String output = loadFixture(fixtureName);

        VerdictExtractionResult result = extractor.extract(output, "BULLISH", "fixture thesis");

        assertEquals("SUCCESS", result.getStatus());
        assertNotNull(result.getStance());
        assertNotNull(result.getConfidence());
        assertNotNull(result.getHorizonDays());
        assertTrue(result.getHorizonDays() >= VerdictContract.MIN_HORIZON_DAYS);
        assertTrue(result.getHorizonDays() <= VerdictContract.MAX_HORIZON_DAYS);
        assertTrue(result.getRiskPoints().size() <= VerdictContract.MAX_POINTS_COUNT);
        assertTrue(result.getWatchPoints().size() <= VerdictContract.MAX_POINTS_COUNT);
    }

    @Test
    void extract_success_withLowercaseEnumsAndStringNumbers() throws Exception {
        VerdictExtractionResult result = extractor.extract(
                loadFixture("neutral-string-fields.md"), null, "thesis");

        assertEquals("NEUTRAL", result.getStance());
        assertEquals("HOLD", result.getAction());
        assertEquals(new BigDecimal("58"), result.getConfidence());
        assertEquals(3, result.getHorizonDays());
    }

    @Test
    void extract_success_withInvalidActionDropsAction() throws Exception {
        VerdictExtractionResult result = extractor.extract(
                loadFixture("bearish-invalid-action.md"), null, "thesis");

        assertEquals("BEARISH", result.getStance());
        assertNull(result.getAction());
        assertEquals(new BigDecimal("21.50"), result.getEntryPrice());
    }

    @Test
    void extract_partial_whenVerdictEndTagMissing() {
        String output = "<verdict_json>{\"stance\":\"BULLISH\"}";

        VerdictExtractionResult result = extractor.extract(output, "NEUTRAL", "thesis");

        assertEquals("PARTIAL", result.getStatus());
        assertEquals("NEUTRAL", result.getStance());
        assertEquals("WATCH", result.getAction());
    }

    @Test
    void extract_failed_whenInvalidStanceHasNoFallback() {
        String output = "<verdict_json>{\"stance\":\"UNKNOWN\"}</verdict_json>";

        VerdictExtractionResult result = extractor.extract(output, null, "thesis");

        assertEquals("FAILED", result.getStatus());
        assertEquals("UNKNOWN", result.getStance());
        assertNull(result.getAction());
    }

    private String loadFixture(String name) throws Exception {
        try (var in = getClass().getResourceAsStream("/verdict-fixtures/" + name)) {
            assertNotNull(in, "fixture not found: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
