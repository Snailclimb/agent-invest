package com.agentinvest.agent.core.agent;

import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.infrastructure.llm.LlmResilienceDecorator;
import com.agentinvest.agent.infrastructure.llm.LLMSmartRoutingService;
import com.agentinvest.agent.infrastructure.llm.ResilientAgentScopeModel;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class AgentScopeStreamFailureTest {
    @Test
    void sharedBudgetCountsRetryAndStopsBeforeSecondProviderAttempt() {
        var calls = new AtomicInteger();
        Model raw = mock(Model.class);
        when(raw.getModelName()).thenReturn("budget-model");
        when(raw.stream(any(), any(), any())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            return Flux.error(new IOException("before response"));
        });
        var budget = new com.agentinvest.agent.core.model.AnalysisExecutionBudget(Duration.ofSeconds(10), 1, 5);
        var output = new TestAgent(wrap(raw), new Toolkit()).analyze(
                AnalysisContext.builder().sessionId("retry-budget").executionBudget(budget).build(), ignored -> { });
        assertThat(calls).hasValue(1);
        assertThat(budget.snapshot().modelCalls()).isEqualTo(1);
        assertThat(budget.snapshot().failureCode()).isEqualTo("ANALYSIS_MODEL_BUDGET_EXHAUSTED");
        assertThat(output.getStatus()).isEqualTo(AgentOutput.AgentStatus.FAILED);
    }

    @Test
    void realSdkRejectsWholeToolBatchWhenSharedBudgetIsInsufficient() {
        var tool = new SideEffectTool();
        var toolkit = new Toolkit();
        toolkit.registerTool(tool);
        Model raw = mock(Model.class);
        when(raw.getModelName()).thenReturn("tool-budget-model");
        when(raw.stream(any(), any(), any())).thenReturn(Flux.just(ChatResponse.builder()
                .content(List.of(
                        ToolUseBlock.builder().id("one").name("place_marker").content("{\"value\":\"a\"}").build(),
                        ToolUseBlock.builder().id("two").name("place_marker").content("{\"value\":\"b\"}").build()))
                .finishReason("tool_calls").build()));
        var budget = new com.agentinvest.agent.core.model.AnalysisExecutionBudget(Duration.ofSeconds(10), 5, 1);
        var output = new TestAgent(wrap(raw), toolkit).analyze(
                AnalysisContext.builder().sessionId("tool-budget").executionBudget(budget).build(), ignored -> { });
        assertThat(tool.calls).hasValue(0);
        assertThat(budget.snapshot().toolCalls()).isZero();
        assertThat(budget.snapshot().failureCode()).isEqualTo("ANALYSIS_TOOL_BUDGET_EXHAUSTED");
        assertThat(output.getStatus()).isEqualTo(AgentOutput.AgentStatus.FAILED);
    }

    @Test
    void realSdkWithinBudgetRunsToolsAndProducesFinalAnswer() {
        var tool = new SideEffectTool();
        var toolkit = new Toolkit();
        toolkit.registerTool(tool);
        Model raw = mock(Model.class);
        var calls = new AtomicInteger();
        when(raw.getModelName()).thenReturn("tool-budget-model");
        when(raw.stream(any(), any(), any())).thenAnswer(invocation -> calls.incrementAndGet() == 1
                ? Flux.just(ChatResponse.builder().content(List.of(ToolUseBlock.builder().id("one")
                        .name("place_marker").content("{\"value\":\"a\"}").build()))
                        .usage(new ChatUsage(10, 5, 6, 2, 4, 0, 0))
                        .finishReason("tool_calls").build())
                : Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text("完整答案").build()))
                        .usage(new ChatUsage(30, 20, 8, 3, 15, 10, 0))
                        .finishReason("stop").build()));
        var budget = new com.agentinvest.agent.core.model.AnalysisExecutionBudget(Duration.ofSeconds(10), 2, 1);
        var recorder = mock(com.agentinvest.agent.core.port.LlmUsageRecorderPort.class);
        var output = new TestAgent(wrap(raw), toolkit, recorder).analyze(
                AnalysisContext.builder().sessionId("tool-within-budget").executionBudget(budget).build(), ignored -> { });
        assertThat(tool.calls).hasValue(1);
        assertThat(budget.snapshot().modelCalls()).isEqualTo(2);
        assertThat(budget.snapshot().toolCalls()).isEqualTo(1);
        assertThat(output.getStatus()).isEqualTo(AgentOutput.AgentStatus.COMPLETED);
        assertThat(output.getFullOutput()).isEqualTo("完整答案");
        var usage = org.mockito.ArgumentCaptor.forClass(com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand.class);
        org.mockito.Mockito.verify(recorder, org.mockito.Mockito.times(2)).recordModelInvocation(usage.capture());
        assertThat(usage.getAllValues()).allSatisfy(row -> {
            assertThat(row.status()).isEqualTo("COMPLETED");
            assertThat(row.attemptCount()).isEqualTo(1);
            assertThat(row.sessionId()).isEqualTo("tool-within-budget");
        });
        assertThat(usage.getAllValues().stream().map(row -> row.callId()).distinct()).hasSize(2);
        assertThat(usage.getAllValues()).extracting(row -> row.providerUsage()).containsExactly(
                new com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage(10, 5, 6, 2, 4, 0),
                new com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage(30, 20, 8, 3, 15, 10));
        org.mockito.Mockito.verifyNoMoreInteractions(recorder);
    }

    @Test
    void sharedDeadlineCancelsModelAndPreservesAlreadyStreamedText() {
        var cancelled = new AtomicInteger();
        Model raw = mock(Model.class);
        when(raw.getModelName()).thenReturn("deadline-model");
        when(raw.stream(any(), any(), any())).thenReturn(Flux.concat(
                Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text("预算内已生成的正文").build())).build()),
                Flux.<ChatResponse>never()).doOnCancel(cancelled::incrementAndGet));
        var budget = new com.agentinvest.agent.core.model.AnalysisExecutionBudget(Duration.ofMillis(500), 10, 10);
        var messages = new ArrayList<AgentMessage>();
        var output = new TestAgent(wrap(raw), new Toolkit()).analyze(
                AnalysisContext.builder().sessionId("deadline-partial").executionBudget(budget).build(), messages::add);
        assertThat(cancelled).hasValue(1);
        assertThat(output.getStatus()).isEqualTo(AgentOutput.AgentStatus.FAILED);
        assertThat(output.getFullOutput()).contains("预算内已生成的正文", "输出已中断");
        assertThat(budget.snapshot().failureCode()).isEqualTo("ANALYSIS_DEADLINE_EXCEEDED");
        assertThat(messages).anyMatch(message -> message.getPartialOutput() != null
                && message.getPartialOutput().contains("预算内已生成的正文"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text", "thinking", "tool"})
    void realSdkDoesNotRetryAfterVisibleTextThinkingOrToolFragment(String kind) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        SideEffectTool tool = new SideEffectTool();
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(tool);
        ContentBlock block = switch (kind) {
            case "thinking" -> ThinkingBlock.builder().thinking("思考片段").build();
            case "tool" -> ToolUseBlock.builder().id("call-1").name("place_marker").content("{\"value\":\"").build();
            default -> TextBlock.builder().text("第一段正文").build();
        };
        Model raw = mock(Model.class);
        when(raw.getModelName()).thenReturn("fake-stream");
        when(raw.stream(any(), any(), any())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            return Flux.concat(Flux.just(ChatResponse.builder().content(List.of(block)).build()),
                    Flux.error(new IOException("断流")));
        });
        var agent = new TestAgent(wrap(raw), toolkit);
        var messages = new ArrayList<AgentMessage>();
        var output = agent.analyze(AnalysisContext.builder().sessionId("partial-" + kind).userId(7L).build(), messages::add);
        assertThat(calls).hasValue(1);
        assertThat(output.getStatus()).isEqualTo(AgentOutput.AgentStatus.FAILED);
        assertThat(messages).noneMatch(m -> m.getType() == AgentMessage.MessageType.AGENT_OUTPUT && m.isContentOverride());
        assertThat(tool.calls).hasValue(0);
        var error = messages.stream().filter(m -> m.getType() == AgentMessage.MessageType.AGENT_ERROR).findFirst().orElseThrow();
        if (kind.equals("text")) {
            assertThat(messages).anyMatch(m -> "第一段正文".equals(m.getContent()));
            assertThat(output.getFullOutput()).contains("第一段正文", "输出已中断");
            assertThat(error.getPartialOutput()).isEqualTo(output.getFullOutput());
            var fixture = tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
            java.nio.file.Files.writeString(java.nio.file.Path.of("target/b1-sse-events.json"), fixture.writeValueAsString(messages));
            java.nio.file.Files.writeString(java.nio.file.Path.of("target/b1-failed-output.json"), fixture.writeValueAsString(output));
        } else if (kind.equals("thinking")) {
            assertThat(messages).anyMatch(m -> "思考片段".equals(m.getReasoningContent()));
        } else {
            assertThat(messages).anyMatch(m -> m.getType() == AgentMessage.MessageType.TOOL_CALL);
        }
    }

    @Test
    void realSdkPreResponseRecoveryPublishesOnlyOneFinalAnswer() {
        AtomicInteger calls = new AtomicInteger();
        Model raw = mock(Model.class);
        when(raw.getModelName()).thenReturn("fake-stream");
        when(raw.stream(any(), any(), any())).thenAnswer(invocation -> calls.incrementAndGet() == 1
                ? Flux.error(new IOException("before output"))
                : Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text("完整答案").build())).finishReason("stop").build()));
        var messages = new ArrayList<AgentMessage>();
        var output = new TestAgent(wrap(raw), new Toolkit()).analyze(
                AnalysisContext.builder().sessionId("recovered").userId(7L).build(), messages::add);
        assertThat(calls).hasValue(2);
        assertThat(output.getStatus()).isEqualTo(AgentOutput.AgentStatus.COMPLETED);
        assertThat(output.getFullOutput()).isEqualTo("完整答案");
        assertThat(messages.stream().filter(AgentMessage::isContentOverride).count()).isEqualTo(1);
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void roleBudgetCancellationStopsModelWithoutStartingAnotherAttempt() throws Exception {
        var subscriptions = new AtomicInteger();
        var cancellations = new AtomicInteger();
        var subscribed = new java.util.concurrent.CountDownLatch(1);
        Model raw = mock(Model.class);
        when(raw.getModelName()).thenReturn("fake-stream");
        when(raw.stream(any(), any(), any())).thenReturn(Flux.<ChatResponse>never()
                .doOnSubscribe(ignored -> { subscriptions.incrementAndGet(); subscribed.countDown(); })
                .doOnCancel(cancellations::incrementAndGet));
        var agent = new TestAgent(wrap(raw), new Toolkit());
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var running = executor.submit(() -> agent.analyze(
                    AnalysisContext.builder().sessionId("cancelled-budget").build(), ignored -> { }));
            assertThat(subscribed.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            running.cancel(true);
        }
        assertThat(subscriptions).hasValue(1);
        assertThat(cancellations).hasValue(1);
    }

    private Model wrap(Model raw) {
        var retry = RetryConfig.custom().maxAttempts(3).waitDuration(Duration.ofMillis(1))
                .retryExceptions(IOException.class).build();
        var decorator = new LlmResilienceDecorator(CircuitBreakerRegistry.ofDefaults(), RetryRegistry.of(retry),
                BulkheadRegistry.ofDefaults(), RateLimiterRegistry.ofDefaults());
        return new ResilientAgentScopeModel(raw, "fake", AgentRole.RESEARCHER, decorator, mock(LLMSmartRoutingService.class));
    }

    public static class SideEffectTool {
        final AtomicInteger calls = new AtomicInteger();
        @Tool(name = "place_marker", description = "test only")
        public String placeMarker(@ToolParam(name = "value", description = "marker") String value) {
            calls.incrementAndGet(); return value;
        }
    }

    private static class TestAgent extends BaseAgent {
        private final Model model;
        private final Toolkit toolkit;
        TestAgent(Model model, Toolkit toolkit) {
            this(model, toolkit, null);
        }
        TestAgent(Model model, Toolkit toolkit, com.agentinvest.agent.core.port.LlmUsageRecorderPort recorder) {
            super(AgentRole.RESEARCHER, null, null, recorder, new InMemoryAgentStateStore());
            this.model = model;
            this.toolkit = toolkit;
        }
        @Override
        public AgentOutput analyze(AnalysisContext context, Consumer<AgentMessage> consumer) {
            var react = configureReactRuntime(ReActAgent.builder().name("test").model(model).toolkit(toolkit)
                    .modelExecutionConfig(defaultModelExecutionConfig()).maxIters(3), null, context,
                    new com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation(model, "fake", "fake-model", false)).build();
            try {
                return buildSuccessOutput(executeReactStream(react, Msg.builder().role(MsgRole.USER).textContent("test").build(), consumer, context),
                        System.currentTimeMillis());
            } catch (Exception error) {
                return handleAnalysisError(context, error, System.currentTimeMillis(), consumer);
            }
        }
    }
}
