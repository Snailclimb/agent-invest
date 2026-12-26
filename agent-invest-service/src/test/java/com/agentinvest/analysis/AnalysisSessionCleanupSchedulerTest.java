package com.agentinvest.analysis;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.application.ExecutionStrategyRegistry;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AnalysisSessionCleanupSchedulerTest {

    @Test
    void onlyDurablyExpiredCreatedSessionsAreRemovedFromRuntime() {
        var engine = new AgentOrchestrator(mock(ExecutionStrategyRegistry.class), new ExecutionEventPublisher(),
                mock(MemoryStorePort.class), mock(SkillKnowledgePort.class));
        var expired = engine.createSession(AnalysisContext.builder().sessionId("expired").build());
        var running = engine.createSession(AnalysisContext.builder().sessionId("running").build());
        running.start();
        var sessions = mock(AnalysisSessionDomainService.class);
        when(sessions.expireCreatedSessions()).thenReturn(List.of("expired"), List.of());
        var scheduler = new AnalysisSessionCleanupScheduler(sessions, engine, mock(ObjectProvider.class));

        scheduler.cleanup();
        scheduler.cleanup();

        assertThat(engine.getSession("expired")).isNull();
        assertThat(expired.getErrorMessage()).isEqualTo("未在有效期内建立连接");
        assertThat(engine.getSession("running")).isSameAs(running);
    }

    @Test
    void unavailableDatabaseDoesNotInventExpiryAndStillRunsRetentionCleanup() {
        var sessions = mock(AnalysisSessionDomainService.class);
        var engine = mock(AgentOrchestrator.class);
        when(sessions.expireCreatedSessions()).thenThrow(new IllegalStateException("database offline"));
        new AnalysisSessionCleanupScheduler(sessions, engine, mock(ObjectProvider.class)).cleanup();
        verify(engine, never()).expireCreatedSession(anyString());
        verify(engine).cleanupExpiredSessions();
    }
}
