package com.agentinvest.analysis;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalysisReferencePriceMigrationTest {

    @Test
    void migrationRepairsOnlyPendingReferencePricesFromFrozenQuote() throws IOException {
        String resourcePath = "/db/migration/V26__repair_analysis_reference_price.sql";
        try (InputStream input = getClass().getResourceAsStream(resourcePath)) {
            assertNotNull(input, "reference price repair migration must exist");
            String sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);

            assertTrue(sql.contains("analysis_verdict"));
            assertTrue(sql.contains("analysis_verification"));
            assertTrue(sql.contains("data_snapshot ->> 'quotePrice'"));
            assertTrue(sql.contains("analysis_verification.status = 'PENDING'"));
            assertTrue(sql.contains("entry_price IS DISTINCT FROM"));
        }
    }

    @Test
    void migrationFallsBackToSuccessfulQuoteToolEvidence() throws IOException {
        String resourcePath = "/db/migration/V27__repair_analysis_reference_price_from_evidence.sql";
        try (InputStream input = getClass().getResourceAsStream(resourcePath)) {
            assertNotNull(input, "tool evidence reference price repair migration must exist");
            String sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);

            assertTrue(sql.contains("analysis_session.tool_evidence"));
            assertTrue(sql.contains("get_stock_quote"));
            assertTrue(sql.contains("SUCCESS"));
            assertTrue(sql.contains("analysis_verification.status = 'PENDING'"));
            assertTrue(sql.contains("entry_price IS DISTINCT FROM"));
        }
    }
}
