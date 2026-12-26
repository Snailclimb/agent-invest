package com.agentinvest.agent.core.agent;

import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.ConcurrentSessionModificationException;
import io.agentscope.core.state.InMemoryAgentStateStore;
import org.junit.jupiter.api.Test;
import reactor.core.Exceptions;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BaseAgentCoreLogicTest {

    @Test
    void shouldExtractCoreThesisFromTagFirst() {
        TestableAgent agent = new TestableAgent();
        String text = "分析内容...\n<core_thesis>看多，核心证据：营收增长</core_thesis>\n结尾";
        String thesis = agent.extract(text);
        assertEquals("看多，核心证据：营收增长", thesis);
    }

    @Test
    void shouldFallbackToLabelWhenNoTag() {
        TestableAgent agent = new TestableAgent();
        String text = "分析内容...\n核心论点：短期震荡偏强\n\n更多内容";
        String thesis = agent.extract(text);
        assertEquals("短期震荡偏强", thesis);
    }

    @Test
    void shouldDetermineBullishAndBearishStance() {
        TestableAgent agent = new TestableAgent();
        assertEquals("BULLISH", agent.stance("看多 买入 上涨 突破"));
        assertEquals("BEARISH", agent.stance("看空 卖出 下跌 跌破"));
        assertEquals("NEUTRAL", agent.stance("中性观望"));
    }

    @Test
    void shouldBuildCompletedOutput() {
        TestableAgent agent = new TestableAgent();
        AgentOutput output = agent.success("报告\n<core_thesis>中期看多</core_thesis>", System.currentTimeMillis() - 10);
        assertEquals(AgentOutput.AgentStatus.COMPLETED, output.getStatus());
        assertEquals("中期看多", output.getCoreThesis());
        assertTrue(output.getDurationMs() >= 0);
    }

    @Test
    void resolveErrorMessageUnwrapsReactorRetryExhaustedToRootCause() {
        TestableAgent agent = new TestableAgent();
        String vendorBody = "余额不足或无可用资源包,请充值。";
        String upstreamMsg = "HTTP request failed with status 429 | " + vendorBody;
        Throwable upstream = new RuntimeException(upstreamMsg);
        RuntimeException retryExhausted = Exceptions.retryExhausted("Retries exhausted: 1/1", upstream);
        assertEquals(upstreamMsg, agent.resolve(retryExhausted));
    }

    @Test
    void handleAnalysisErrorSurfacesRootCauseWhenWrappedByReactorRetry() {
        TestableAgent agent = new TestableAgent();
        List<AgentMessage> messages = new ArrayList<>();
        String upstreamMsg = "HTTP request failed with status 429 | 余额不足或无可用资源包,请充值。";
        Exception ex = Exceptions.retryExhausted("Retries exhausted: 1/1", new RuntimeException(upstreamMsg));
        AgentOutput out = agent.fail(
                AnalysisContext.builder().stockCode("sz002460").build(),
                ex,
                messages::add);
        assertEquals(AgentOutput.AgentStatus.FAILED, out.getStatus());
        assertEquals(upstreamMsg, out.getErrorMessage());
        assertTrue(messages.stream().anyMatch(m ->
                m.getType() == AgentMessage.MessageType.AGENT_ERROR && upstreamMsg.equals(m.getContent())));
    }

    @Test
    void roleFailureDoesNotInventAnotherModelCallOrDoubleCountUsage() {
        CapturingUsageLogService usageLogService = new CapturingUsageLogService();
        TestableAgent agent = new TestableAgent(usageLogService);
        List<AgentMessage> messages = new ArrayList<>();
        AnalysisContext context = AnalysisContext.builder()
                .userId(1L)
                .sessionId("session-failed")
                .stockCode("sh600519")
                .stockName("贵州茅台")
                .build();
        RoutedInvocation routedInvocation = new RoutedInvocation(null, "glm", "glm-4", true);

        AgentOutput out = agent.fail(
                context,
                new RuntimeException("provider timeout"),
                messages::add,
                routedInvocation);

        assertEquals(AgentOutput.AgentStatus.FAILED, out.getStatus());
        org.junit.jupiter.api.Assertions.assertNull(usageLogService.status);

    }

    @Test
    void executeReactStreamClosesPerAnalysisAgentWhenStreamFails() {
        TestableAgent agent = new TestableAgent();
        ReActAgent reactAgent = mock(ReActAgent.class);
        when(reactAgent.streamEvents(anyList(), any(RuntimeContext.class)))
                .thenReturn(Flux.error(new RuntimeException("stream failed")));

        assertThrows(RuntimeException.class, () -> agent.executeReact(
                reactAgent,
                Msg.builder().textContent("analyze").build(),
                AnalysisContext.builder().sessionId("session-close").build()));

        verify(reactAgent).close();
    }

    @Test
    void uncontestedAnalysisPersistsAndReturnsFinalAnswer() {
        InMemoryAgentStateStore store = new InMemoryAgentStateStore();
        TestableAgent agent = new TestableAgent(null, store);
        AnalysisContext context = AnalysisContext.builder().userId(8L).sessionId("normal-analysis").build();
        Model model = mock(Model.class);
        when(model.getModelName()).thenReturn("test-model");
        when(model.stream(anyList(), any(), any())).thenReturn(Flux.just(ChatResponse.builder()
                .content(List.of(TextBlock.builder().text("正常分析结果").build()))
                .finishReason("stop").build()));

        var result = agent.executeReact(agent.configuredReact(model, context),
                Msg.builder().textContent("分析").build(), context);

        assertEquals("正常分析结果", result.text());
        var saved = store.getVersioned("8", "normal-analysis:" + AgentRole.RESEARCHER.getCode(),
                "agent_state", AgentState.class);
        assertTrue(saved.isPresent());
        assertTrue(saved.version() > 0);
        assertTrue(saved.value().getContext().stream()
                .anyMatch(message -> "正常分析结果".equals(message.getTextContent())));
    }

    @Test
    void staleAnalysisMustNotOverwriteNewerSessionState() {
        InMemoryAgentStateStore store = new InMemoryAgentStateStore();
        TestableAgent agent = new TestableAgent(null, store);
        AnalysisContext context = AnalysisContext.builder()
                .userId(7L).sessionId("conflicting-analysis").build();
        String runtimeSessionId = "conflicting-analysis:" + AgentRole.RESEARCHER.getCode();
        AgentState newerState = AgentState.builder().build();
        newerState.setSummary("另一个执行者已保存的新结果");
        Model model = mock(Model.class);
        when(model.getModelName()).thenReturn("test-model");
        when(model.stream(anyList(), any(), any())).thenAnswer(ignored -> Flux.defer(() -> {
            // 模型请求进行期间，模拟另一实例先完成同一用户/会话/角色的状态保存。
            store.save("7", runtimeSessionId, "agent_state", newerState);
            return Flux.just(ChatResponse.builder()
                    .content(List.of(TextBlock.builder().text("迟到的分析结果").build()))
                    .finishReason("stop").build());
        }));
        ReActAgent reactAgent = agent.configuredReact(model, context);

        List<AgentMessage> messages = new ArrayList<>();
        var conflict = assertThrows(ConcurrentSessionModificationException.class, () ->
                agent.executeReactStreamWithUsage(reactAgent, Msg.builder().textContent("分析").build(),
                        messages::add, context));
        assertTrue(messages.stream().anyMatch(message ->
                message.getType() == AgentMessage.MessageType.AGENT_OUTPUT
                        && "迟到的分析结果".equals(message.getContent())));
        assertTrue(messages.stream().noneMatch(AgentMessage::isContentOverride),
                "保存冲突前只能发送增量，不能发送最终覆盖答案");
        AgentOutput failed = agent.fail(context, conflict, messages::add);
        AgentMessage error = messages.getLast();
        assertEquals(AgentMessage.MessageType.AGENT_ERROR, error.getType());
        assertEquals(AgentOutput.AgentStatus.FAILED, error.getStatus());
        assertTrue(error.isContentOverride(), "角色失败说明必须替换未保存的增量正文");
        assertEquals(failed.getErrorMessage(), error.getContent());

        assertEquals("另一个执行者已保存的新结果",
                store.get("7", runtimeSessionId, "agent_state", AgentState.class)
                        .orElseThrow().getSummary());
    }

    private static class TestableAgent extends BaseAgent {

        TestableAgent() {
            this(null);
        }

        TestableAgent(LlmUsageRecorderPort usageLogService) {
            this(usageLogService, new InMemoryAgentStateStore());
        }

        TestableAgent(LlmUsageRecorderPort usageLogService, InMemoryAgentStateStore store) {
            super(AgentRole.RESEARCHER, null, null, usageLogService, store);
        }

        ReActAgent configuredReact(Model model, AnalysisContext context) {
            return configureReactRuntime(ReActAgent.builder().name("test-researcher").model(model),
                    null, context).build();
        }

        @Override
        public AgentOutput analyze(AnalysisContext context, Consumer<AgentMessage> messageConsumer) {
            return null;
        }

        String extract(String output) {
            return extractCoreThesis(output);
        }

        String stance(String output) {
            return determineStance(output);
        }

        AgentOutput success(String output, long startTime) {
            return buildSuccessOutput(output, startTime);
        }

        String resolve(Throwable t) {
            return resolveErrorMessage(t);
        }

        AgentOutput fail(AnalysisContext ctx, Exception ex, Consumer<AgentMessage> consumer) {
            return handleAnalysisError(ctx, ex, System.currentTimeMillis() - 1, consumer);
        }

        AgentOutput fail(AnalysisContext ctx, Exception ex, Consumer<AgentMessage> consumer,
                         RoutedInvocation routedInvocation) {
            return handleAnalysisError(ctx, ex, System.currentTimeMillis() - 1, consumer, routedInvocation);
        }

        ReactStreamResult executeReact(ReActAgent reactAgent, Msg msg, AnalysisContext context) {
            return executeReactStreamWithUsage(reactAgent, msg, ignored -> {}, context);
        }
    }

    private static class CapturingUsageLogService implements LlmUsageRecorderPort {
        @Override
        public void recordModelInvocation(ModelInvocationRecordCommand command) {
            throw new AssertionError("No model was invoked by this error handler");
        }
        @Override
        public void recordRequestInvocation(RequestInvocationRecordCommand command) {
            throw new AssertionError("Stock role must not record independent news requests");
        }
        private String providerId;
        private String modelName;
        private String status;
        private String errorMessage;
        private boolean fallbackUsed;

        @Override
        public void record(UsageRecordCommand command) {
            this.providerId = command.providerId();
            this.modelName = command.modelName();
            this.status = command.status();
            this.errorMessage = command.errorMessage();
            this.fallbackUsed = command.fallbackUsed();
        }

        @Override
        public void recordDirectInvocation(DirectInvocationRecordCommand command) {
            throw new UnsupportedOperationException("not used");
        }
    }
}
