package com.agentinvest.agent.application;

import com.agentinvest.agent.core.agent.BaseAgent;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AgentCommandTest {

    @Test
    void retryUsesReplacementConsumerAndDefaultRetryKeepsOriginalConsumer() {
        BaseAgent agent = mock(BaseAgent.class);
        AnalysisContext context = AnalysisContext.builder().sessionId("retry-test").build();
        Consumer<AgentMessage> original = mock(Consumer.class);
        Consumer<AgentMessage> replacement = mock(Consumer.class);
        AgentOutput output = AgentOutput.success(AgentRole.RESEARCHER, "done", "thesis");
        when(agent.getRole()).thenReturn(AgentRole.RESEARCHER);
        when(agent.analyze(eq(context), any())).thenReturn(output);
        AgentCommand command = new AgentCommand(agent, context, original);

        assertThat(command.call()).isSameAs(output);
        assertThat(command.retry(replacement)).isSameAs(output);
        assertThat(command.retry()).isSameAs(output);

        var order = inOrder(agent);
        order.verify(agent).analyze(context, original);
        order.verify(agent).analyze(context, replacement);
        order.verify(agent).analyze(context, original);
    }

    @Test
    void retryAfterFailureClearsErrorAndDeliversMessagesToReplacementConsumer() {
        BaseAgent agent = mock(BaseAgent.class);
        AnalysisContext context = AnalysisContext.builder().build();
        Consumer<AgentMessage> original = mock(Consumer.class);
        Consumer<AgentMessage> replacement = mock(Consumer.class);
        AgentMessage message = mock(AgentMessage.class);
        when(agent.getRole()).thenReturn(AgentRole.RESEARCHER);
        when(agent.analyze(context, original)).thenThrow(new IllegalStateException("failed"));
        when(agent.analyze(context, replacement)).thenAnswer(invocation -> {
            replacement.accept(message);
            return AgentOutput.success(AgentRole.RESEARCHER, "recovered", "thesis");
        });
        AgentCommand command = new AgentCommand(agent, context, original);
        org.assertj.core.api.Assertions.assertThatThrownBy(command::call)
                .isInstanceOf(IllegalStateException.class);

        assertThat(command.retry(replacement).getFullOutput()).isEqualTo("recovered");
        assertThat(command.getError()).isNull();
        verify(replacement).accept(message);
        verifyNoInteractions(original);
    }
}
