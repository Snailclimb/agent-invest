package com.agentinvest.analysis.verification;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class AnalysisStanceMigrationPostgresIntegrationTest {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_PASSWORD", "fixture").withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    private static JdbcTemplate jdbc;
    private static String migration;

    @BeforeAll
    static void schema() throws IOException {
        jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/postgres", "postgres", "fixture"));
        Path directory = Path.of("agent-invest-web/src/main/resources/db/migration");
        if (!Files.isDirectory(directory)) directory = Path.of("..").resolve(directory);
        jdbc.execute(Files.readString(directory.resolve("V1__init_schema.sql")));
        jdbc.execute(Files.readString(directory.resolve("V6__analysis_verification.sql")));
        jdbc.execute(Files.readString(directory.resolve("V28__analysis_verification_result_version.sql")));
        migration = Files.readString(directory.resolve("V36__retire_inferred_analysis_stances.sql"));
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE analysis_session, analysis_verdict, analysis_verification");
    }

    @Test
    void retiresInferredHitOnceAndKeepsOriginalEvidence() {
        String report = "<verdict_json>{\"action\":\"WATCH\",\"entryPrice\":10}</verdict_json>";
        seed("hit", "SUCCESS", "NEUTRAL", report);
        jdbc.update("""
                INSERT INTO analysis_verification (verdict_id, session_id, user_id, stock_code, status,
                    verify_at, verified_at, direction_hit, target_hit, stop_loss_hit, score, return_pct, detail, version)
                SELECT id, session_id, user_id, stock_code, 'VERIFIED', '2026-01-10', '2026-01-12',
                    true, false, true, 80, 2, '{"calculationVersion":"old"}', 7 FROM analysis_verdict
                """);

        jdbc.execute(migration);

        assertThat(jdbc.queryForObject("""
                SELECT extraction_status = 'FAILED' AND stance = 'UNKNOWN' AND action IS NULL AND confidence IS NULL
                    AND data_snapshot @> '{"quotePrice":10,
                        "qualityCheck":{"status":"INCOMPLETE","structuredActionAccepted":false},
                        "legacyStanceV36":{"extractionStatus":"SUCCESS","stance":"NEUTRAL",
                            "action":"WATCH","confidence":70,
                            "qualityCheck":{"status":"MATCHED","structuredActionAccepted":true}}}'
                FROM analysis_verdict
                """, Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT status = 'SKIPPED' AND version = 8 AND verified_at IS NULL AND direction_hit IS NULL
                    AND target_hit IS NULL AND stop_loss_hit IS NULL AND score IS NULL AND return_pct = 2
                    AND detail @> '{"calculationVersion":"old",
                        "legacyStanceV36":{"status":"VERIFIED","directionHit":true,"version":7,
                            "targetHit":false,"stopLossHit":true,"score":80,"verifiedAt":"2026-01-12T00:00:00"}}'
                FROM analysis_verification
                """, Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT outputs #>> '{agentOutputs,PORTFOLIO_MANAGER,fullOutput}' FROM analysis_session
                """, String.class)).isEqualTo(report);
        String repaired = snapshot();
        jdbc.execute(migration);
        assertThat(snapshot()).isEqualTo(repaired);
    }

    @Test
    void skipsPendingFallbackAndRetiresInvalidStanceEvenWithoutTask() {
        seed("waiting", "PARTIAL", "BEARISH", null);
        seed("invalid", "SUCCESS", "UNKNOWN", null);
        jdbc.update("UPDATE analysis_verdict SET data_snapshot = NULL, extraction_error = 'bad tag'");
        jdbc.update("""
                INSERT INTO analysis_verification (verdict_id, session_id, user_id, stock_code, status, verify_at)
                SELECT id, session_id, user_id, stock_code, 'PENDING', now()
                FROM analysis_verdict WHERE session_id = 'waiting'
                """);

        jdbc.execute(migration);

        assertThat(jdbc.queryForList("""
                SELECT session_id FROM analysis_verdict WHERE extraction_status = 'FAILED' AND stance = 'UNKNOWN'
                    AND data_snapshot #>> '{legacyStanceV36,extractionError}' = 'bad tag'
                """, String.class)).containsExactlyInAnyOrder("waiting", "invalid");
        assertThat(jdbc.queryForObject("""
                SELECT session_id = 'waiting' AND status = 'SKIPPED' AND version = 1
                    AND detail #>> '{legacyStanceV36,status}' = 'PENDING'
                FROM analysis_verification
                """, Boolean.class)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"建议先观察", "<verdict_json>{broken}</verdict_json>",
            "<verdict_json>{\"stance\":null}</verdict_json>", "<verdict_json>{\"stance\":\"WATCH\"}</verdict_json>",
            "<verdict_json>{\"stance\":\"\\u0000\"}</verdict_json>",
            "<verdict_json>{\"stance\":\"BULLISH\"} {\"stance\":\"BEARISH\"}</verdict_json>",
            "<verdict_json>{\"stance\":\"BULLISH\",\"stance\":\"BEARISH\"}</verdict_json>",
            "<verdict_json>{\"stance\":\"BULLISH\"}</verdict_json><verdict_json>{\"stance\":\"BEARISH\"}</verdict_json>"})
    void unusableManagerClaimCannotSustainLegacySuccess(String report) {
        seed("bad-report", "SUCCESS", "BULLISH", report);
        jdbc.execute(migration);
        assertThat(jdbc.queryForObject("SELECT extraction_status FROM analysis_verdict", String.class))
                .isEqualTo("FAILED");
    }

    @Test
    void preservesExplicitNeutralAliasesMissingEvidenceAndAlreadyFailedExtractions() {
        seed("neutral", "SUCCESS", "NEUTRAL", "观察\n<verdict_json>\n{\n  \"stance\":\" neutral \"\n}\n</verdict_json>");
        seed("alias", "SUCCESS", "BULLISH", "<verdict_json>{\"stance\":\"neutral-bullish\"}</verdict_json>");
        seed("space", "SUCCESS", "BEARISH", "<verdict_json>{\"stance\":\"weak bearish\"}</verdict_json>");
        seed("unknown-source", "SUCCESS", "NEUTRAL", null);
        seed("blank", "SUCCESS", "BULLISH", " \t\n");
        seed("failed", "FAILED", "UNKNOWN", "建议先观察");
        jdbc.update("""
                INSERT INTO analysis_verification (verdict_id, session_id, user_id, stock_code, status,
                    verify_at, direction_hit, score)
                SELECT id, session_id, user_id, stock_code, 'VERIFIED', now(), true, 80
                FROM analysis_verdict WHERE extraction_status = 'SUCCESS'
                """);
        String before = snapshot();
        jdbc.execute(migration);
        assertThat(snapshot()).isEqualTo(before);
    }

    private void seed(String id, String status, String stance, String report) {
        jdbc.update("""
                INSERT INTO analysis_session (id, user_id, stock_code, outputs)
                SELECT ?, id, '600519', jsonb_build_object('agentOutputs', jsonb_build_object(
                    'PORTFOLIO_MANAGER', jsonb_build_object('fullOutput', ?::text)))
                FROM "user" WHERE username = 'admin'
                """, id, report);
        jdbc.update("""
                INSERT INTO analysis_verdict (session_id, user_id, stock_code, extraction_status, stance,
                    action, confidence, data_snapshot)
                SELECT id, user_id, stock_code, ?, ?, 'WATCH', 70,
                    '{"quotePrice":10,"qualityCheck":{"status":"MATCHED","structuredActionAccepted":true}}'
                FROM analysis_session WHERE id = ?
                """, status, stance, id);
    }

    private String snapshot() {
        return jdbc.queryForObject("""
                SELECT jsonb_agg(jsonb_build_array(s, v, t) ORDER BY s.id)::text
                FROM analysis_session s JOIN analysis_verdict v ON v.session_id = s.id
                LEFT JOIN analysis_verification t ON t.verdict_id = v.id
                """, String.class);
    }
}
