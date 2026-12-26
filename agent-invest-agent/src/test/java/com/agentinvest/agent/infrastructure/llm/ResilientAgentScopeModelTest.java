package com.agentinvest.agent.infrastructure.llm;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.agentinvest.agent.core.model.AgentRole;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.Model;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class ResilientAgentScopeModelTest {

    private Model delegate;
    private LlmResilienceDecorator resilienceDecorator;
    private LLMSmartRoutingService routingService;

    @BeforeEach
    void setUp() {
        delegate = mock(Model.class);
        resilienceDecorator = mock(LlmResilienceDecorator.class);
        routingService = mock(LLMSmartRoutingService.class);
        when(resilienceDecorator.decorateFlux(eq("deepseek"), eq(AgentRole.RESEARCHER), any()))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    Supplier<Flux<ChatResponse>> supplier = invocation.getArgument(2);
                    return supplier.get();
                });
    }

    @Test
    void streamRecordsSuccessAndLatencyAfterCompletion() {
        when(delegate.stream(any(), any(), any()))
                .thenReturn(Flux.just(mock(ChatResponse.class)));
        ResilientAgentScopeModel model = new ResilientAgentScopeModel(
                delegate,
                "deepseek",
                AgentRole.RESEARCHER,
                resilienceDecorator,
                routingService);

        model.stream(null, null, null).blockLast();

        verify(routingService).recordSuccess(eq("deepseek"), anyLong());
    }

    @Test
    void sdkRetryIsDisabledWhileTimeoutAndGenerationOptionsArePreserved() {
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.empty());
        var model = new ResilientAgentScopeModel(delegate, "deepseek", AgentRole.RESEARCHER, resilienceDecorator, routingService);
        var options = io.agentscope.core.model.GenerateOptions.builder().temperature(0.3)
                .executionConfig(io.agentscope.core.model.ExecutionConfig.builder().maxAttempts(5)
                        .timeout(java.time.Duration.ofSeconds(9)).build()).build();
        model.stream(null, null, options).blockLast();
        var captor = org.mockito.ArgumentCaptor.forClass(io.agentscope.core.model.GenerateOptions.class);
        verify(delegate).stream(any(), any(), captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().getExecutionConfig().getMaxAttempts()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(captor.getValue().getExecutionConfig().getTimeout()).isEqualTo(java.time.Duration.ofSeconds(9));
        org.assertj.core.api.Assertions.assertThat(captor.getValue().getTemperature()).isEqualTo(0.3);
    }

    @Test
    void streamRecordsFailureAfterTerminalError() {
        when(delegate.stream(any(), any(), any()))
                .thenReturn(Flux.error(new IllegalStateException("provider failed")));
        ResilientAgentScopeModel model = new ResilientAgentScopeModel(
                delegate,
                "deepseek",
                AgentRole.RESEARCHER,
                resilienceDecorator,
                routingService);

        assertThatThrownBy(() -> model.stream(null, null, null).blockLast())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("provider failed");

        verify(routingService).recordFailure("deepseek");
    }
}
