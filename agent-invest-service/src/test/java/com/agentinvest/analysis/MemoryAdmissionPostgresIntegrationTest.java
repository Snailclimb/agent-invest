package com.agentinvest.analysis;

import com.agentinvest.agent.application.MemoryConfigService;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.MemoryConfig;
import com.agentinvest.agent.infrastructure.persistence.MemoryService;
import com.agentinvest.agent.infrastructure.persistence.mapper.MemoryDataMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class MemoryAdmissionPostgresIntegrationTest {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_USER", "agentinvest").withEnv("POSTGRES_PASSWORD", "test-only")
            .withEnv("POSTGRES_DB", "memory_test").withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));
    static JdbcTemplate jdbc;
    static MemoryDataMapper mapper;
    static MemoryService memory;

    @BeforeAll
    static void database() throws Exception {
        var dataSource = new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/memory_test", "agentinvest", "test-only");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE EXTENSION pg_trgm");
        jdbc.execute("""
                CREATE TABLE analysis_session (id VARCHAR(50) PRIMARY KEY, user_id BIGINT NOT NULL,
                    stock_code VARCHAR(10) NOT NULL, session_status VARCHAR(20), outputs JSONB,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
                CREATE TABLE analysis_verdict (id BIGSERIAL PRIMARY KEY, session_id VARCHAR(50) UNIQUE,
                    user_id BIGINT, stock_code VARCHAR(10), extraction_status VARCHAR(20), data_snapshot JSONB);
                CREATE TABLE key_facts (id BIGSERIAL PRIMARY KEY, user_id BIGINT, stock_code VARCHAR(10),
                    content TEXT, type VARCHAR(20), source_agent VARCHAR(30), source_session VARCHAR(50),
                    importance_score NUMERIC, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
                CREATE TABLE memory (user_id BIGINT, stock_code VARCHAR(10), summary TEXT, key_facts_count INT,
                    rounds_count INT, updated_at TIMESTAMP, PRIMARY KEY(user_id, stock_code));
                CREATE TABLE recent_rounds (id BIGSERIAL PRIMARY KEY, user_id BIGINT, stock_code VARCHAR(10),
                    round_number INT, session_id VARCHAR(50), agent_role VARCHAR(30), core_thesis TEXT,
                    full_output TEXT, created_at TIMESTAMP);
                """);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setMapperLocations(new ClassPathResource("mapper/MemoryDataMapper.xml"));
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(MemoryDataMapper.class);
        var configs = mock(MemoryConfigService.class);
        when(configs.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 12, 500));
        memory = new MemoryService(mapper, configs, new DataSourceTransactionManager(dataSource));
        memory.init();
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE analysis_session, analysis_verdict, key_facts, memory, recent_rounds RESTART IDENTITY");
    }

    @ParameterizedTest
    @CsvSource({"MATCHED,SUCCESS,true", "CONFLICT,SUCCESS,false", "INCOMPLETE,SUCCESS,false",
            "UNVERIFIED,SUCCESS,false", "UNKNOWN,SUCCESS,false", "MATCHED,FAILED,false",
            "MATCHED,PARTIAL,false", ",SUCCESS,false"})
    void allRecallPathsAndDirectWriteUsePersistedQuality(String quality, String extraction, boolean eligible) {
        source("source", 7L, "600519", quality, extraction, "COMPLETED");
        fact("source", 7L, "600519"); // 模拟升级前已写入的历史观点。
        jdbc.update("INSERT INTO memory(user_id,stock_code,summary) VALUES (7,'600519','legacy poison')");
        assertThat(mapper.isEligibleDecisionSource(7L, "600519", "source")).isEqualTo(eligible);
        memory.persistContext(context("source"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recent_rounds", Integer.class)).isEqualTo(eligible ? 1 : 0);
        var context = context("next");
        memory.enrichContext(context);
        if (eligible) {
            assertThat(context.formatMemoryForPrompt()).contains("历史模型观点", "会话=source", "分析时间=",
                    "核验=MATCHED", "核对字段=entryPrice", "不代表观点、预测或投资决策正确")
                    .doesNotContain("legacy poison", "历史关键事实");
        } else {
            assertThat(context.formatMemoryForPrompt()).isNull();
        }
        // 记忆准入失败不修改已经完成的会话和原始输出。
        assertThat(jdbc.queryForObject("SELECT session_status FROM analysis_session WHERE id='source'", String.class))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT outputs->>'body' FROM analysis_session WHERE id='source'", String.class))
                .isEqualTo("完整原始分析");
    }

    @Test
    void eligibleDecisionPersistsAndRecallRechecksQualityInsteadOfTrustingSummaryCache() {
        source("qualified", 7L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
        memory.persistContext(context("qualified"));
        assertThat(mapper.recallKeyFacts(7L, "600519", "", 12)).singleElement().asString()
                .contains("会话=qualified", "模型观点");
        assertThat(jdbc.queryForObject("SELECT summary FROM memory", String.class)).contains("会话=qualified");
        jdbc.update("UPDATE analysis_verdict SET data_snapshot = '{\"qualityCheck\":{\"status\":\"CONFLICT\"}}'");
        assertThat(mapper.recallKeyFacts(7L, "600519", "", 12)).isEmpty();
        assertThat(mapper.loadSummary(7L, "600519")).isEmpty();
        // 原摘要仍在历史存储中，读取不会让它绕过新的核验状态。
        assertThat(jdbc.queryForObject("SELECT summary FROM memory", String.class)).contains("qualified");
    }

    @Test
    void recallRequiresMatchingUserStockAndCompletedSourceWithVerdict() {
        source("own", 7L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
        source("other-user", 8L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
        source("other-stock", 7L, "000001", "MATCHED", "SUCCESS", "COMPLETED");
        source("running", 7L, "600519", "MATCHED", "SUCCESS", "RUNNING");
        source("wrong-owner", 7L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
        jdbc.update("UPDATE analysis_session SET user_id=8 WHERE id='wrong-owner'");
        source("wrong-stock", 7L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
        jdbc.update("UPDATE analysis_session SET stock_code='000001' WHERE id='wrong-stock'");
        for (var id : List.of("own", "other-user", "other-stock", "running", "wrong-owner", "wrong-stock", "missing")) {
            fact(id, 7L, "600519");
        }
        assertThat(mapper.recallKeyFacts(7L, "600519", "", 12)).singleElement().asString().contains("会话=own");
        assertThat(mapper.loadSummary(7L, "600519")).singleElement().asString().contains("会话=own");
        assertThat(mapper.recallKeyFacts(8L, "600519", "", 12)).isEmpty();
        assertThat(mapper.recallKeyFacts(7L, "000001", "", 12)).isEmpty();
        assertThat(mapper.isEligibleDecisionSource(7L, "600519", "other-user")).isFalse();
        assertThat(mapper.isEligibleDecisionSource(7L, "600519", "other-stock")).isFalse();
    }

    @Test
    void summaryAloneHasNoAdmissionAndRecentOpinionsRespectLimitAndTimeOrder() {
        jdbc.update("INSERT INTO memory(user_id,stock_code,summary) VALUES (7,'600519','untraceable')");
        assertThat(mapper.loadSummary(7L, "600519")).isEmpty();
        for (var id : List.of("older", "newer")) {
            source(id, 7L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
            fact(id, 7L, "600519");
        }
        jdbc.update("UPDATE key_facts SET created_at='2025-01-01' WHERE source_session='older'");
        assertThat(mapper.recallKeyFacts(7L, "600519", "", 1)).singleElement().asString().contains("会话=newer");
        assertThat(mapper.loadSummary(7L, "600519")).singleElement().asString().contains("会话=newer");
    }

    @Test
    void provenanceDoesNotConsumeEntireOpinionBudgetWithLongFieldList() {
        String id = "s".repeat(50);
        source(id, 7L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
        jdbc.update("UPDATE analysis_verdict SET data_snapshot = ?::jsonb",
                "{\"qualityCheck\":{\"status\":\"MATCHED\",\"checks\":[{\"status\":\"MATCH\",\"field\":\""
                        + "field".repeat(20) + "\"}]}}");
        memory.persistContext(context(id));
        var recalled = context("next");
        memory.enrichContext(recalled);
        assertThat(recalled.formatMemoryForPrompt()).contains("会话=" + id, "…] 模型观点");
    }

    @Test
    void memoryTransactionRollsBackAllWritesWithoutChangingSession() {
        source("rollback", 7L, "600519", "MATCHED", "SUCCESS", "COMPLETED");
        jdbc.execute("ALTER TABLE memory ADD CONSTRAINT reject_test_memory CHECK (false)");
        try (var logs = new ScopedLogCapture(MemoryService.class)) {
            memory.persistContext(context("rollback"));
            assertThat(logs.appender.list).anySatisfy(event -> {
                assertThat(event.getFormattedMessage()).contains("memory_persist_failed", "sessionId=rollback");
                assertThat(event.getThrowableProxy()).isNotNull();
                assertThat(event.getThrowableProxy().getClassName())
                        .isEqualTo("org.springframework.dao.DataIntegrityViolationException");
            });
            assertThat(jdbc.queryForObject("SELECT count(*) FROM recent_rounds", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM key_facts", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT session_status FROM analysis_session", String.class)).isEqualTo("COMPLETED");
        } finally {
            jdbc.execute("ALTER TABLE memory DROP CONSTRAINT reject_test_memory");
        }
    }

    private void source(String id, long userId, String stock, String quality, String extraction, String status) {
        jdbc.update("INSERT INTO analysis_session(id,user_id,stock_code,session_status,outputs) VALUES (?,?,?,?,?::jsonb)",
                id, userId, stock, status, "{\"body\":\"完整原始分析\"}");
        String snapshot = quality == null ? "{}" : "{\"qualityCheck\":{\"status\":\"" + quality
                + "\",\"checks\":[{\"field\":\"entryPrice\",\"status\":\"MATCH\"}]}}";
        jdbc.update("INSERT INTO analysis_verdict(session_id,user_id,stock_code,extraction_status,data_snapshot) VALUES (?,?,?,?,?::jsonb)",
                id, userId, stock, extraction, snapshot);
    }

    private void fact(String session, long userId, String stock) {
        jdbc.update("INSERT INTO key_facts(user_id,stock_code,source_session,type,source_agent,content) VALUES (?,?,?,'DECISION','PORTFOLIO_MANAGER',?)",
                userId, stock, session, "模型观点:" + session);
    }

    private AnalysisContext context(String session) {
        return AnalysisContext.builder().sessionId(session).userId(7L).stockCode("600519")
                .agentOutputs(Map.of(AgentRole.PORTFOLIO_MANAGER,
                        AgentOutput.success(AgentRole.PORTFOLIO_MANAGER, "完整原始分析", "模型观点"))).build();
    }
}
