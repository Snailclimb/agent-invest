package com.agentinvest.agent.infrastructure.persistence;

import com.agentinvest.agent.application.MemoryConfigService;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.MemoryConfig;
import com.agentinvest.agent.infrastructure.persistence.mapper.MemoryDataMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MemoryServiceTest {

    @Test
    void enrichContext_trimsPromptMemoryByUserConfig() {
        MemoryDataMapper mapper = mock(MemoryDataMapper.class);
        MemoryConfigService configService = mock(MemoryConfigService.class);
        MemoryService service = memoryService(mapper, configService);
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .stockCode("600519")
                .build();

        when(configService.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 12, 400));
        when(mapper.recallKeyFacts(7L, "600519", "", 12)).thenReturn(facts(30));
        when(mapper.loadSummary(7L, "600519")).thenReturn(List.of("摘".repeat(800)));

        service.enrichContext(context);

        assertEquals(12, context.getRecalledFacts().size());
        assertEquals(400, context.getHistorySummary().length());
        String prompt = context.formatMemoryForPrompt();
        assertEquals(12, bulletCount(prompt));
        assertEquals(400, summaryText(prompt).length());
        verify(mapper).recallKeyFacts(7L, "600519", "", 12);
    }

    @Test
    void enrichContext_keepsBackendPromptSafetyLimitWhenConfigIsTooLarge() {
        MemoryDataMapper mapper = mock(MemoryDataMapper.class);
        MemoryConfigService configService = mock(MemoryConfigService.class);
        MemoryService service = memoryService(mapper, configService);
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .stockCode("600519")
                .build();

        when(configService.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 100, 2000));
        when(mapper.recallKeyFacts(7L, "600519", "", AnalysisContext.MEMORY_PROMPT_MAX_FACTS))
                .thenReturn(facts(30));
        when(mapper.loadSummary(7L, "600519")).thenReturn(List.of("摘".repeat(1200)));

        service.enrichContext(context);

        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS, context.getRecalledFacts().size());
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_SUMMARY_LENGTH, context.getHistorySummary().length());
        String prompt = context.formatMemoryForPrompt();
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS, bulletCount(prompt));
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_SUMMARY_LENGTH, summaryText(prompt).length());
        verify(mapper).recallKeyFacts(7L, "600519", "", AnalysisContext.MEMORY_PROMPT_MAX_FACTS);
    }

    @Test
    void enrichContext_defaultsInvalidPromptLimitsToSafetyLimit() {
        MemoryDataMapper mapper = mock(MemoryDataMapper.class);
        MemoryConfigService configService = mock(MemoryConfigService.class);
        MemoryService service = memoryService(mapper, configService);
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .stockCode("600519")
                .build();

        when(configService.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 0, -1));
        when(mapper.recallKeyFacts(7L, "600519", "", AnalysisContext.MEMORY_PROMPT_MAX_FACTS))
                .thenReturn(facts(30));
        when(mapper.loadSummary(7L, "600519")).thenReturn(List.of("摘".repeat(1200)));

        service.enrichContext(context);

        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS, context.getRecalledFacts().size());
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_SUMMARY_LENGTH, context.getHistorySummary().length());
        verify(mapper).recallKeyFacts(7L, "600519", "", AnalysisContext.MEMORY_PROMPT_MAX_FACTS);
    }

    @Test
    void enrichContext_scopesSameStockByUserId() {
        MemoryDataMapper mapper = mock(MemoryDataMapper.class);
        MemoryConfigService configService = mock(MemoryConfigService.class);
        MemoryService service = memoryService(mapper, configService);
        AnalysisContext userA = AnalysisContext.builder()
                .userId(7L)
                .stockCode("600519")
                .build();
        AnalysisContext userB = AnalysisContext.builder()
                .userId(8L)
                .stockCode("600519")
                .build();

        when(configService.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 5, 200));
        when(configService.getConfig(8L)).thenReturn(new MemoryConfig(true, "", 4, 5, 5, 200));
        when(mapper.recallKeyFacts(7L, "600519", "", 5)).thenReturn(List.of("fact-a"));
        when(mapper.recallKeyFacts(8L, "600519", "", 5)).thenReturn(List.of("fact-b"));
        when(mapper.loadSummary(7L, "600519")).thenReturn(List.of("summary-a"));
        when(mapper.loadSummary(8L, "600519")).thenReturn(List.of("summary-b"));

        service.enrichContext(userA);
        service.enrichContext(userB);

        assertEquals(List.of("fact-a"), userA.getRecalledFacts());
        assertEquals("summary-a", userA.getHistorySummary());
        assertEquals(List.of("fact-b"), userB.getRecalledFacts());
        assertEquals("summary-b", userB.getHistorySummary());
        verify(mapper).recallKeyFacts(7L, "600519", "", 5);
        verify(mapper).recallKeyFacts(8L, "600519", "", 5);
        verify(mapper).loadSummary(7L, "600519");
        verify(mapper).loadSummary(8L, "600519");
    }

    @Test
    void persistContext_scopesWritesByUserId() {
        MemoryDataMapper mapper = mock(MemoryDataMapper.class);
        MemoryConfigService configService = mock(MemoryConfigService.class);
        MemoryService service = memoryService(mapper, configService);
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .sessionId("session-1")
                .stockCode("600519")
                .agentOutputs(Map.of(
                        AgentRole.PORTFOLIO_MANAGER,
                        AgentOutput.success(AgentRole.PORTFOLIO_MANAGER, "full output", "core thesis")
                ))
                .build();

        when(configService.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 2, 5, 8, 100));
        when(mapper.isEligibleDecisionSource(eq(7L), eq("600519"), any())).thenReturn(true);
        when(mapper.loadSummary(7L, "600519")).thenReturn(List.of("可追溯观点摘录"));
        when(mapper.countKeyFacts(7L, "600519")).thenReturn(3);
        when(mapper.countRecentRounds(7L, "600519")).thenReturn(2);

        service.persistContext(context);

        verify(mapper).insertRecentRound(
                eq(7L),
                eq("600519"),
                eq(1),
                eq("session-1"),
                eq(AgentRole.PORTFOLIO_MANAGER.getCode()),
                eq("core thesis"),
                eq("full output"),
                any(LocalDateTime.class)
        );
        verify(mapper).cleanupRecentRounds(7L, "600519", 2);
        verify(mapper).insertKeyFact(
                eq(7L),
                eq("600519"),
                eq("core thesis"),
                eq("DECISION"),
                eq(AgentRole.PORTFOLIO_MANAGER.getCode()),
                eq("session-1"),
                eq(0.8),
                any(LocalDateTime.class)
        );
        verify(mapper).cleanupKeyFacts(7L, "600519", 8);
        verify(mapper).countKeyFacts(7L, "600519");
        verify(mapper).countRecentRounds(7L, "600519");
        verify(mapper).upsertMemory(
                eq(7L),
                eq("600519"),
                eq("可追溯观点摘录"),
                eq(3),
                eq(2),
                any(LocalDateTime.class)
        );
    }

    @Test
    void persistContext_pgvectorStillEnforcesKeyFactRetention() {
        MemoryDataMapper mapper = mock(MemoryDataMapper.class);
        MemoryConfigService configService = mock(MemoryConfigService.class);
        MemoryService service = memoryService(mapper, configService);
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L)
                .sessionId("session-vector")
                .stockCode("600519")
                .agentOutputs(Map.of(
                        AgentRole.PORTFOLIO_MANAGER,
                        AgentOutput.success(AgentRole.PORTFOLIO_MANAGER, "full output", "core thesis")
                ))
                .build();

        when(configService.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 2, 5, 8, 100));
        when(mapper.countEmbeddingColumn()).thenReturn(1);
        when(mapper.isEligibleDecisionSource(eq(7L), eq("600519"), any())).thenReturn(true);
        when(mapper.loadSummary(7L, "600519")).thenReturn(List.of("可追溯观点摘录"));
        when(mapper.countKeyFacts(7L, "600519")).thenReturn(3);
        when(mapper.countRecentRounds(7L, "600519")).thenReturn(2);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "pgvectorEnabled", true);

        service.persistContext(context);

        verify(mapper).insertKeyFactWithEmbedding(
                eq(7L),
                eq("600519"),
                eq("core thesis"),
                eq("DECISION"),
                eq(AgentRole.PORTFOLIO_MANAGER.getCode()),
                eq("session-vector"),
                eq(0.8),
                any(String.class),
                any(LocalDateTime.class)
        );
        verify(mapper).cleanupKeyFacts(7L, "600519", 8);
    }

    @Test
    void memoryOperations_skipWhenUserIdMissing() {
        MemoryDataMapper mapper = mock(MemoryDataMapper.class);
        MemoryConfigService configService = mock(MemoryConfigService.class);
        MemoryService service = memoryService(mapper, configService);
        AnalysisContext context = AnalysisContext.builder()
                .stockCode("600519")
                .sessionId("session-1")
                .build();

        service.enrichContext(context);
        service.persistContext(context);

        verifyNoInteractions(mapper, configService);
    }

    @Test
    void directWriteWithoutEligiblePersistedSourceDoesNotWriteAnything() {
        var mapper = mock(MemoryDataMapper.class);
        var configs = mock(MemoryConfigService.class);
        var service = memoryService(mapper, configs);
        when(configs.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 12, 400));
        var context = decisionContext();
        service.persistContext(context);
        verify(mapper).isEligibleDecisionSource(7L, "600519", "denied");
        org.mockito.Mockito.verifyNoMoreInteractions(mapper);
    }

    @Test
    void incompleteManagerOutputCannotEnterMemoryEvenWithValidQualitySource() {
        var mapper = mock(MemoryDataMapper.class);
        var configs = mock(MemoryConfigService.class);
        when(configs.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 12, 400));
        var context = decisionContext();
        var outputs = context.getAgentOutputs();
        outputs.get(AgentRole.PORTFOLIO_MANAGER).setStatus(AgentOutput.AgentStatus.FAILED);
        context.setAgentOutputs(outputs);
        memoryService(mapper, configs).persistContext(context);
        verifyNoInteractions(mapper);
    }

    @Test
    void recallFailureClearsBothStaleAndPartiallyLoadedMemory() {
        var mapper = mock(MemoryDataMapper.class);
        var configs = mock(MemoryConfigService.class);
        when(configs.getConfig(7L)).thenReturn(new MemoryConfig(true, "", 4, 5, 12, 400));
        when(mapper.recallKeyFacts(7L, "600519", "", 12)).thenReturn(List.of("partial"));
        when(mapper.loadSummary(7L, "600519")).thenThrow(new IllegalStateException("database unavailable"));
        var context = decisionContext();
        context.setHistorySummary("stale");
        context.setRecalledFacts(List.of("stale"));
        memoryService(mapper, configs).enrichContext(context);
        assertTrue(context.getRecalledFacts().isEmpty());
        org.junit.jupiter.api.Assertions.assertNull(context.formatMemoryForPrompt());
    }

    private AnalysisContext decisionContext() {
        return AnalysisContext.builder().userId(7L).stockCode("600519").sessionId("denied")
                .agentOutputs(Map.of(AgentRole.PORTFOLIO_MANAGER,
                        AgentOutput.success(AgentRole.PORTFOLIO_MANAGER, "正文", "观点"))).build();
    }

    private static List<String> facts(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> "fact-" + i)
                .toList();
    }

    private static long bulletCount(String prompt) {
        return prompt.lines()
                .filter(line -> line.startsWith("- "))
                .count();
    }

    private static String summaryText(String prompt) {
        String marker = "### 历史观点摘录\n";
        int start = prompt.indexOf(marker);
        assertTrue(start >= 0);
        start += marker.length();
        int end = prompt.indexOf("\n\n", start);
        assertTrue(end > start);
        return prompt.substring(start, end);
    }

    private static MemoryService memoryService(
            MemoryDataMapper mapper, MemoryConfigService configService) {
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
        MemoryService service = new MemoryService(mapper, configService, transactionManager);
        service.init();
        return service;
    }
}
