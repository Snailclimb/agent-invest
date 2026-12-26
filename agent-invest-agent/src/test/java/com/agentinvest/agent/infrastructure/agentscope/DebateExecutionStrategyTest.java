package com.agentinvest.agent.infrastructure.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.agentinvest.agent.application.AgentFactory;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.application.prompt.PromptTemplateManager;
import com.agentinvest.agent.application.prompt.DebatePromptBudgetService;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.debate.DebaterOutputParser;
import com.agentinvest.agent.infrastructure.llm.LLMProviderManager;
import com.agentinvest.agent.infrastructure.llm.LlmUsageLogService;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DebateExecutionStrategyTest {

    @Test
    void directDebaterDeadlinePreservesPartialBodyInContextAndRoleError() {
        var providers = mock(LLMProviderManager.class);
        var prompts = mock(PromptTemplateManager.class);
        var promptBudget = mock(DebatePromptBudgetService.class);
        org.mockito.Mockito.when(prompts.getPrompt(any(String.class), any(AnalysisContext.class))).thenReturn("contract");
        org.mockito.Mockito.when(promptBudget.renderWithinBudget(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(AnalysisContext.class)))
                .thenReturn("system");
        var model = mock(io.agentscope.core.model.Model.class);
        var cancelled = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.when(model.stream(any(), any(), any())).thenReturn(reactor.core.publisher.Flux.concat(
                reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(List.of(
                        io.agentscope.core.message.TextBlock.builder().text("辩手已有观点").build())).build()),
                reactor.core.publisher.Flux.<io.agentscope.core.model.ChatResponse>never())
                .doOnCancel(cancelled::incrementAndGet));
        org.mockito.Mockito.when(providers.getModelByProviderId("test", AgentRole.DEBATER_1)).thenReturn(model);
        var recorder = mock(LlmUsageLogService.class);
        var strategy = new DebateExecutionStrategy(mock(AgentFactory.class), mock(ExecutionEventPublisher.class),
                providers, prompts, recorder, mock(SupplementalAgentRunner.class),
                new DebaterOutputParser(), promptBudget);
        var budget = new com.agentinvest.agent.core.model.AnalysisExecutionBudget(java.time.Duration.ofMillis(500), 10, 10);
        var context = AnalysisContext.builder().stockCode("600000").executionBudget(budget).build();
        var slot = com.agentinvest.agent.core.model.debate.DebaterSlot.builder().id("DEBATER_1")
                .role(AgentRole.DEBATER_1).providerId("test").label("test").build();
        var messages = new java.util.ArrayList<AgentMessage>();
        com.agentinvest.agent.core.model.debate.DebaterResult result = org.springframework.test.util.ReflectionTestUtils
                .invokeMethod(strategy, "executeDebater", slot, 0, context, List.of(),
                        new com.agentinvest.agent.core.model.debate.DebateConfig("AUTO", 1, List.of(), 4000),
                        (Consumer<AgentMessage>) messages::add);
        assertThat(result.isFailed()).isTrue();
        assertThat(result.getFullOutput()).contains("辩手已有观点", "输出已中断");
        assertThat(context.getAgentOutputs().get(AgentRole.DEBATER_1).getStatus())
                .isEqualTo(com.agentinvest.agent.core.model.AgentOutput.AgentStatus.FAILED);
        assertThat(messages).anyMatch(message -> message.getPartialOutput() != null
                && message.getPartialOutput().contains("辩手已有观点"));
        assertThat(cancelled).hasValue(1);
        var usage = ArgumentCaptor.forClass(com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand.class);
        verify(recorder).recordModelInvocation(usage.capture());
        assertThat(usage.getValue().attemptCount()).isEqualTo(1);
        assertThat(usage.getValue().status()).isEqualTo("FAILED");
        org.mockito.Mockito.verifyNoMoreInteractions(recorder);
    }

    @Test
    void executeSupplementalAnalysis_delegatesToSharedRunnerWithDebateStrategy() {
        SupplementalAgentRunner runner = mock(SupplementalAgentRunner.class);
        DebateExecutionStrategy strategy = new DebateExecutionStrategy(
                mock(AgentFactory.class),
                mock(ExecutionEventPublisher.class),
                mock(LLMProviderManager.class),
                mock(PromptTemplateManager.class),
                mock(LlmUsageLogService.class),
                runner,
                new DebaterOutputParser(),
                mock(DebatePromptBudgetService.class));
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("debate-session")
                .stockCode("600519")
                .build();
        Consumer<AgentMessage> consumer = message -> { };

        strategy.executeSupplementalAnalysis(context, consumer);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentRole>> roles = ArgumentCaptor.forClass(List.class);
        verify(runner).run(eq("debate"), eq(context), roles.capture(), any());
        assertThat(roles.getValue()).containsExactly(
                AgentRole.TECHNICAL_ANALYST,
                AgentRole.SENTIMENT_ANALYST);
    }
}
