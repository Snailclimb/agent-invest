package com.agentinvest.analysis;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnalysisResumeServiceTest {
    private final AgentOrchestrator orchestrator = mock(AgentOrchestrator.class);
    private final AnalysisSessionDomainService sessions = mock(AnalysisSessionDomainService.class);
    private final AnalysisTicketService tickets = mock(AnalysisTicketService.class);
    private final AnalysisResumeService service = new AnalysisResumeService(orchestrator, sessions, tickets);

    @Test
    void rejectsOtherUsersBeforeConsultingMemoryOrIssuingCredentials() {
        assertThatThrownBy(() -> service.prepare(99L, "s", 0)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(orchestrator, tickets);
    }

    @Test
    void returnsPersistedTerminalResultEvenAfterMemoryHistoryHasGone() {
        var outputs = Map.<String, Object>of("agentOutputs", Map.of("RESEARCHER", Map.of("content", "fixed")));
        when(sessions.getBySessionIdAndUser("s", 42L)).thenReturn(AnalysisSessionEntity.builder()
                .id("s").userId(42L).sessionStatus("COMPLETED").outputs(outputs).build());
        var result = service.prepare(42L, "s", 123);
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.outputs()).isEqualTo(outputs);
        assertThat(result.ticket()).isNull();
        verifyNoInteractions(orchestrator, tickets);
    }

    @Test
    void resumeTicketIsSingleUseBoundToSessionCursorAndCannotStartAnAnalysis() {
        var session = runningSession();
        Map<String, String> stored = new ConcurrentHashMap<>();
        doAnswer(call -> { stored.put(call.getArgument(0), call.getArgument(1)); return null; })
                .when(tickets).saveTicket(anyString(), anyString(), eq(Duration.ofSeconds(30)));
        when(tickets.consumeTicket(anyString(), anyString()))
                .thenAnswer(call -> stored.remove(call.getArgument(0), call.getArgument(1)));
        String ticket = service.prepare(42L, "s", 0).ticket();
        assertThat(tickets.consumeTicket(ticket, "s")).isFalse();
        assertThatThrownBy(() -> service.consume("other", ticket, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.consume("s", ticket, 1)).isInstanceOf(BusinessException.class);
        assertThat(service.consume("s", ticket, 0)).isSameAs(session);
        assertThatThrownBy(() -> service.consume("s", ticket, 0)).isInstanceOf(BusinessException.class);
        verify(sessions, never()).markRunning(any());
        verify(orchestrator, never()).execute(any());
    }

    @Test
    void expiredAndFutureCursorsDoNotIssueTicketAndCreatedSessionIsNeverStarted() {
        var session = runningSession();
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "A"));
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "B"));
        assertThatThrownBy(() -> service.prepare(42L, "s", 0))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(3006));
        assertThatThrownBy(() -> service.prepare(42L, "s", 3))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(400));
        when(sessions.getBySessionIdAndUser("s", 42L)).thenReturn(AnalysisSessionEntity.builder()
                .id("s").userId(42L).sessionStatus("CREATED").build());
        assertThat(service.prepare(42L, "s", 2).ticket()).isNull();
        verifyNoInteractions(tickets);
        verify(sessions, never()).markRunning(any());
    }

    private AnalysisSession runningSession() {
        var session = new AnalysisSession(AnalysisContext.builder().sessionId("s").userId(42L).build(),
                1, 100, Duration.ofMinutes(1), Clock.systemUTC());
        session.start();
        when(orchestrator.getSession("s")).thenReturn(session);
        when(sessions.getBySessionIdAndUser("s", 42L)).thenReturn(AnalysisSessionEntity.builder()
                .id("s").userId(42L).sessionStatus("RUNNING").build());
        return session;
    }
}
