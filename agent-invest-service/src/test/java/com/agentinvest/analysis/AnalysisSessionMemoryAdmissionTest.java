package com.agentinvest.analysis;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.analysis.verification.AnalysisVerdictService;
import com.agentinvest.notification.event.NotificationEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AnalysisSessionMemoryAdmissionTest {
    private final AnalysisVerdictService verdicts = mock(AnalysisVerdictService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final AnalysisSessionService sessions = new AnalysisSessionService(events, verdicts, null, null, Clock.systemUTC());

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void admissionFollowsCommittedVerdictEvenWhenNotificationFails(boolean admitted) {
        var context = context();
        when(verdicts.captureVerdict(context)).thenReturn(admitted);
        doThrow(new IllegalStateException("通知故障")).when(events).publishEvent(any(Object.class));
        assertThat(sessions.afterCompleted(context)).isEqualTo(admitted);
        verify(events).publishEvent(any(NotificationEvent.class));
    }

    @Test
    void qualityFailureDeniesMemoryButStillPublishesCompletedNotification() {
        var context = context();
        when(verdicts.captureVerdict(context)).thenThrow(new IllegalStateException("核验落库失败"));
        assertThat(sessions.afterCompleted(context)).isFalse();
        verify(events).publishEvent(any(NotificationEvent.class));
        assertThat(context.getAgentOutputs().get(AgentRole.PORTFOLIO_MANAGER).getFullOutput()).isEqualTo("保留原文");
    }

    @Test
    void targetedAnalystCannotAdmitDecisionMemory() {
        var context = context();
        context.setTargetRoles(List.of("TECHNICAL_ANALYST"));
        assertThat(sessions.afterCompleted(context)).isFalse();
        verifyNoInteractions(verdicts);
    }

    private AnalysisContext context() {
        return AnalysisContext.builder().sessionId("quality").userId(7L).stockCode("600519")
                .agentOutputs(Map.of(AgentRole.PORTFOLIO_MANAGER,
                        AgentOutput.success(AgentRole.PORTFOLIO_MANAGER, "保留原文", "历史观点"))).build();
    }
}
