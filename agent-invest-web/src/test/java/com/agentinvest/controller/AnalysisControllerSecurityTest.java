package com.agentinvest.controller;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.analysis.AnalysisReportService;
import com.agentinvest.analysis.AnalysisAdmissionService;
import com.agentinvest.analysis.AnalysisSessionDomainService;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.analysis.InitiateForm;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.skill.SkillDomainService;
import com.agentinvest.strategy.StrategyDomainService;
import com.agentinvest.strategy.entity.Strategy;
import com.agentinvest.watchlist.WatchlistDomainService;
import com.github.benmanes.caffeine.cache.Cache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AnalysisControllerSecurityTest {

    private AgentOrchestrator orchestrator;
    private AnalysisSessionDomainService sessionService;
    private StrategyDomainService strategyService;
    private RedisTemplate<String, Object> redisTemplate;
    private com.agentinvest.analysis.AnalysisExecutionService executor;
    private AnalysisController controller;
    private AnalysisAdmissionService admission;
    private MarketDataService marketData;

    @BeforeEach
    void setUp() {
        orchestrator = mock(AgentOrchestrator.class);
        sessionService = mock(AnalysisSessionDomainService.class);
        strategyService = mock(StrategyDomainService.class);
        redisTemplate = mock(RedisTemplate.class, RETURNS_DEEP_STUBS);
        executor = mock(com.agentinvest.analysis.AnalysisExecutionService.class);
        admission = mock(AnalysisAdmissionService.class);
        marketData = mock(MarketDataService.class);
        controller = new AnalysisController(orchestrator,
                sessionService,
                executor,
                mock(AnalysisReportService.class),
                mock(com.agentinvest.analysis.AnalysisEvidenceQueryService.class),
                mock(SkillDomainService.class),
                new com.agentinvest.analysis.AnalysisInitiationService(orchestrator, sessionService, strategyService, marketData, mock(WatchlistDomainService.class), admission, new com.agentinvest.analysis.AnalysisTicketService(redisTemplate)),
                new com.agentinvest.analysis.AnalysisTicketService(redisTemplate),
                new com.agentinvest.analysis.AnalysisResumeService(orchestrator, sessionService,
                        new com.agentinvest.analysis.AnalysisTicketService(redisTemplate)));
        ReflectionTestUtils.setField(controller, "sseTimeoutMs", 900_000L);
    }

    @Test
    void rejectedAdmissionDoesNotCreateSessionOrTicket() {
        doThrow(new BusinessException(ResultCode.SERVICE_UNAVAILABLE))
                .when(admission).admit(42L);
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> controller.initiate(new InitiateForm()))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(503));
        }
        verify(strategyService).getDefaultStrategy();
        verifyNoInteractions(sessionService, orchestrator, marketData, redisTemplate, executor);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "UNKNOWN", "DEBATER_1", " TECHNICAL_ANALYST"})
    void invalidTargetRoleIsRejectedBeforeAdmissionAndCreation(String role) {
        InitiateForm form = new InitiateForm();
        form.setTargetRoles(List.of(role));
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> controller.initiate(form)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(admission, sessionService, orchestrator);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void debateWithTargetsIsRejectedBeforeAdmissionAndCreatingSession(boolean explicitStrategy) {
        Strategy strategy = Strategy.builder().id(9L).analysisMode("DEBATE").build();
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析");
        form.setTargetRoles(List.of("TECHNICAL_ANALYST"));
        if (explicitStrategy) {
            form.setStrategyId(9L);
            when(strategyService.getUserStrategyById(9L)).thenReturn(strategy);
        } else {
            when(strategyService.getDefaultStrategy()).thenReturn(strategy);
        }
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> controller.initiate(form))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("辩论模式暂不支持指定角色");
        }
        verifyNoInteractions(admission, marketData, sessionService, orchestrator, redisTemplate, executor);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void unavailableDebaterProviderIsRejectedBeforeAdmission(boolean explicitStrategy) {
        Strategy strategy = Strategy.builder().id(9L).analysisMode("DEBATE").build();
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析");
        if (explicitStrategy) {
            form.setStrategyId(9L);
            when(strategyService.getUserStrategyById(9L)).thenReturn(strategy);
        } else {
            when(strategyService.getDefaultStrategy()).thenReturn(strategy);
        }
        when(strategyService.resolveDebateConfig(strategy)).thenThrow(
                new BusinessException(ResultCode.BAD_REQUEST, "辩手 Provider 已禁用、缺失或不可用: glm"));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> controller.initiate(form))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getCode()).isEqualTo(ResultCode.BAD_REQUEST.getCode()))
                    .hasMessageContaining("辩手 Provider 已禁用、缺失或不可用: glm");
        }
        verifyNoInteractions(admission, marketData, sessionService, orchestrator, redisTemplate, executor);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void invalidSavedMcpBindingsAreRejectedBeforeQuotaOrSessionCreation(boolean explicitStrategy) {
        Strategy strategy = Strategy.builder().analysisMode("PIPELINE")
                .roleMcpServers(Map.of("RESEARCHER", java.util.Arrays.asList(1, null))).build();
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析");
        if (explicitStrategy) {
            form.setStrategyId(9L);
            when(strategyService.getUserStrategyById(9L)).thenReturn(strategy);
        } else {
            when(strategyService.getDefaultStrategy()).thenReturn(strategy);
        }

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> controller.initiate(form))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
                    .hasMessageContaining("roleMcpServers.RESEARCHER[1]");
        }
        verifyNoInteractions(admission, marketData, sessionService, orchestrator, redisTemplate, executor);
    }

    @Test
    void targetsAreDeduplicatedWithoutLosingRequestedScope() {
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析");
        form.setTargetRoles(List.of("TECHNICAL_ANALYST", "TECHNICAL_ANALYST"));
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            controller.initiate(form);
        }
        var captured = org.mockito.ArgumentCaptor.forClass(AnalysisContext.class);
        verify(sessionService).createSession(captured.capture());
        assertThat(captured.getValue().getTargetRoles()).containsExactly("TECHNICAL_ANALYST");
    }

    @Test
    void persistedStatusSurvivesRuntimeEvictionAndUsesOwnershipBoundary() {
        when(sessionService.getBySessionIdAndUser("expired", 42L)).thenReturn(
                com.agentinvest.analysis.entity.AnalysisSessionEntity.builder().id("expired")
                        .sessionStatus("FAILED").outputs(Map.of("failureCode", "START_TIMEOUT",
                                "errorMessage", "未在有效期内建立连接")).build());
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            var response = controller.getSession("expired");
            assertThat(response.getData().getStatus()).isEqualTo("FAILED");
            assertThat(response.getData().getFailureCode()).isEqualTo("START_TIMEOUT");
        }
        verifyNoInteractions(orchestrator);
    }

    @Test
    void initiate_resolvesExplicitStrategyThroughCurrentUserBoundary() {
        Strategy strategy = Strategy.builder()
                .id(9L)
                .userId(42L)
                .analysisMode("PIPELINE")
                .build();
        when(strategyService.getUserStrategyById(9L)).thenReturn(strategy);
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析一下");
        form.setStrategyId(9L);

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            controller.initiate(form);
        }

        verify(strategyService).getUserStrategyById(9L);
        verify(strategyService, never()).getById(9L);
    }

    @Test
    void initiate_persistsSessionBeforeRegisteringItInRuntime() {
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析一下");

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            controller.initiate(form);
        }

        var order = inOrder(strategyService, admission, marketData, sessionService, orchestrator);
        order.verify(strategyService).getDefaultStrategy();
        order.verify(admission).admit(42L);
        order.verify(marketData).getQuote("600000");
        order.verify(sessionService).createSession(any(AnalysisContext.class));
        order.verify(orchestrator).createSession(any(AnalysisContext.class));
    }

    @Test
    void initiateSnapshotsResolvedDebateSlotsAndReturnsMatchingLabels() {
        Strategy strategy = Strategy.builder()
                .id(9L)
                .userId(42L)
                .analysisMode("DEBATE")
                .build();
        DebateConfig resolved = new DebateConfig(
                "ADVERSARIAL",
                1,
                List.of(
                        Map.of("providerId", "glm", "label", "GLM"),
                        Map.of("providerId", "deepseek", "label", "DeepSeek")),
                4000);
        when(strategyService.getUserStrategyById(9L)).thenReturn(strategy);
        when(strategyService.resolveDebateConfig(strategy)).thenReturn(resolved);
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析一下");
        form.setStrategyId(9L);

        Result<com.agentinvest.vo.analysis.InitiateResponse> result;
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            result = controller.initiate(form);
        }

        var contextCaptor = org.mockito.ArgumentCaptor.forClass(AnalysisContext.class);
        verify(sessionService).createSession(contextCaptor.capture());
        assertThat(contextCaptor.getValue().getDebateConfig()).isSameAs(resolved);
        var order = inOrder(strategyService, admission);
        order.verify(strategyService).resolveDebateConfig(strategy);
        order.verify(admission).admit(42L);
        assertThat(result.getData().getDebaterCount()).isEqualTo(2);
        assertThat(result.getData().getDebaterLabels())
                .containsEntry("DEBATER_1", "GLM")
                .containsEntry("DEBATER_2", "DeepSeek");
    }

    @Test
    void initiate_doesNotRegisterRuntimeSessionWhenPersistenceFails() {
        InitiateForm form = new InitiateForm();
        form.setStockCode("600000");
        form.setQuery("分析一下");
        doThrow(new BusinessException(com.agentinvest.common.result.ResultCode.INTERNAL_ERROR,
                "创建分析会话失败"))
                .when(sessionService).createSession(any(AnalysisContext.class));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);

            assertThatThrownBy(() -> controller.initiate(form))
                    .isInstanceOf(BusinessException.class);
        }

        verify(orchestrator, never()).createSession(any(AnalysisContext.class));
    }

    @Test
    void getSession_rejectsSessionOwnedByAnotherUser() {
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("meeting-other")
                .userId(99L)
                .build();
        when(orchestrator.getSession("meeting-other")).thenReturn(new AnalysisSession(context));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> controller.getSession("meeting-other"))
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void getSession_returnsDedicatedStatusInsteadOfInternalSessionObject() {
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("meeting-owned")
                .userId(42L)
                .build();
        when(orchestrator.getSession("meeting-owned")).thenReturn(new AnalysisSession(context));

        Result<?> result;
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            result = controller.getSession("meeting-owned");
        }

        assertThat(result.getData()).isNotInstanceOf(AnalysisSession.class);
    }

    @Test
    void streamAtomicallyConsumesTicket() {
        AnalysisSession session = new AnalysisSession(AnalysisContext.builder()
                .sessionId("meeting-1")
                .userId(42L)
                .build());
        when(orchestrator.getSession("meeting-1")).thenReturn(session);
        when(redisTemplate.execute(any(), anyList(), any())).thenReturn(1L);

        assertThatCode(() -> controller.streamAnalysis("meeting-1", "ticket-1"))
                .doesNotThrowAnyException();

        verify(redisTemplate).execute(any(), anyList(), any());
        verify(redisTemplate, never()).delete("analysis:ticket:ticket-1");
    }

    @Test
    void streamRejectsTicketAfterFirstConsumption() {
        AnalysisSession session = new AnalysisSession(AnalysisContext.builder()
                .sessionId("meeting-once")
                .userId(42L)
                .build());
        when(orchestrator.getSession("meeting-once")).thenReturn(session);
        when(redisTemplate.execute(any(), anyList(), any()))
                .thenReturn(1L, 0L);

        controller.streamAnalysis("meeting-once", "ticket-once");

        assertThatThrownBy(() -> controller.streamAnalysis("meeting-once", "ticket-once"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void wrongMeetingIdDoesNotConsumeTicketForItsBoundSession() {
        AnalysisSession session = new AnalysisSession(AnalysisContext.builder()
                .sessionId("meeting-bound")
                .userId(42L)
                .build());
        when(orchestrator.getSession("meeting-bound")).thenReturn(session);
        when(redisTemplate.execute(any(), anyList(), any()))
                .thenReturn(0L, 1L);

        assertThatThrownBy(() -> controller.streamAnalysis("meeting-wrong", "ticket-bound"))
                .isInstanceOf(BusinessException.class);
        assertThatCode(() -> controller.streamAnalysis("meeting-bound", "ticket-bound"))
                .doesNotThrowAnyException();
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisMissFallsBackToTicketSavedLocallyDuringRedisFailure() {
        AnalysisSession session = new AnalysisSession(AnalysisContext.builder()
                .sessionId("meeting-local")
                .userId(42L)
                .build());
        when(orchestrator.getSession("meeting-local")).thenReturn(session);
        when(redisTemplate.execute(any(), anyList(), any())).thenReturn(0L);
        Cache<String, String> localStore = (Cache<String, String>) ReflectionTestUtils.getField(
                ReflectionTestUtils.getField(controller, "tickets"), "localTicketStore");
        ReflectionTestUtils.setField(ReflectionTestUtils.getField(controller, "tickets"), "localFallbackEnabled", true);
        localStore.put("ticket-local", "meeting-local");

        assertThatCode(() -> controller.streamAnalysis("meeting-local", "ticket-local"))
                .doesNotThrowAnyException();
    }

    @Test
    void resumeRejectsSessionOwnedByAnotherUser() {
        AnalysisSession session = new AnalysisSession(AnalysisContext.builder()
                .sessionId("meeting-resume-other")
                .userId(99L)
                .build());
        when(orchestrator.getSession("meeting-resume-other")).thenReturn(session);

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            assertThatThrownBy(() -> controller.prepareResume("meeting-resume-other", 0))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getCode()).isEqualTo(404));
        }
        verifyNoInteractions(executor, redisTemplate);
    }

    @Test
    void completedSessionReplaysFixedFinalAnswerWithSequenceWithoutRestarting() throws Exception {
        AnalysisSession session = new AnalysisSession(AnalysisContext.builder()
                .sessionId("meeting-resume-done")
                .userId(42L)
                .build());
        session.start();
        session.broadcast(AgentMessage.finalAnswer(AgentRole.PORTFOLIO_MANAGER, "固定最终结论"));
        session.complete();
        session.broadcast(AgentMessage.complete());
        when(orchestrator.getSession("meeting-resume-done")).thenReturn(session);
        when(sessionService.getBySessionIdAndUser("meeting-resume-done", 42L))
                .thenReturn(com.agentinvest.analysis.entity.AnalysisSessionEntity.builder()
                        .id("meeting-resume-done").userId(42L).sessionStatus("COMPLETED").build());
        org.mockito.Mockito.doAnswer(invocation -> {
            return session.subscribeAndReplay(invocation.getArgument(1), invocation.getArgument(2));
        }).when(executor).resume(any(), org.mockito.ArgumentMatchers.anyLong(), any());

        when(redisTemplate.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any()))
                .thenReturn(1L);
        String response;
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                    .standaloneSetup(controller).build();
            response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .get("/api/analysis/stream/meeting-resume-done/resume").param("after", "0").param("ticket", "resume-ticket"))
                    .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .get("/api/analysis/stream/meeting-resume-done/resume").param("after", "0").param("ticket", "resume-ticket"));
        }

        assertThat(response).contains("id:1", "固定最终结论", "id:2", "event:session-complete");
        verify(executor, org.mockito.Mockito.times(2)).resume(any(),
                org.mockito.ArgumentMatchers.anyLong(), any());
        verify(executor, never()).submit(any(), any(), any());
        verifyNoInteractions(admission);
    }

    @Test
    void sseUsesDifferentEventsForRoleAndSessionErrors() {
        String roleEvent = ReflectionTestUtils.invokeMethod(
                controller,
                "resolveSseEventName",
                AgentMessage.error(AgentRole.RESEARCHER, "role failed"));
        String sessionEvent = ReflectionTestUtils.invokeMethod(
                controller,
                "resolveSseEventName",
                AgentMessage.error(null, "session failed"));

        assertThat(roleEvent).isEqualTo("agent-role-error");
        assertThat(sessionEvent).isEqualTo("session-error");
    }
}
