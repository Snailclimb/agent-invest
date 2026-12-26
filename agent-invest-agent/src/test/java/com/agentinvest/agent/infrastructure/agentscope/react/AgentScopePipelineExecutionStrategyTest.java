package com.agentinvest.agent.infrastructure.agentscope.react;

import com.agentinvest.agent.application.AgentFactory;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.agent.BaseAgent;
import com.agentinvest.agent.infrastructure.agentscope.SupplementalAgentProperties;
import com.agentinvest.agent.infrastructure.agentscope.SupplementalAgentRunner;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentScopePipelineExecutionStrategyTest {

    @Test
    void execute_parallelAnalysisTimeout_returnsWithoutWaitingForHangingAgent() {
        AgentFactory agentFactory = mock(AgentFactory.class);
        ExecutionEventPublisher eventPublisher = mock(ExecutionEventPublisher.class);
        BaseAgent hangingAgent = mock(BaseAgent.class);

        when(agentFactory.getAgent(AgentRole.TECHNICAL_ANALYST)).thenReturn(hangingAgent);
        when(hangingAgent.analyze(any(AnalysisContext.class), any(Consumer.class))).thenAnswer(invocation -> {
            try {
                Thread.sleep(Duration.ofSeconds(10));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return AgentOutput.success(AgentRole.TECHNICAL_ANALYST, "late output", "late thesis");
        });

        AgentScopePipelineExecutionStrategy strategy = strategy(
                agentFactory, eventPublisher, Duration.ofMillis(50));
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-timeout")
                .stockCode("600519")
                .targetRoles(List.of(AgentRole.TECHNICAL_ANALYST.getCode()))
                .build();

        long startedAt = System.nanoTime();
        strategy.execute(context, message -> { });
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();

        assertTrue(elapsedMs < 1000, "parallel timeout should return promptly");
        assertEquals("FAILED", context.getExecutionTrace()
                .get(AgentRole.TECHNICAL_ANALYST)
                .getStatus());
    }

    @Test
    void supplementalTimeout_interruptsSlowAgentAndKeepsSuccessfulSibling() throws Exception {
        AtomicLong techStartedAt = new AtomicLong();
        AtomicLong techInterruptedAt = new AtomicLong();
        AtomicLong sentimentStartedAt = new AtomicLong();

        BaseAgent slowTech = mock(BaseAgent.class);
        when(slowTech.analyze(any(AnalysisContext.class), any(Consumer.class))).thenAnswer(inv -> {
            techStartedAt.set(System.nanoTime());
            try {
                Thread.sleep(Duration.ofSeconds(30)); // 模拟慢 LLM，只能被中断打断
                return AgentOutput.success(AgentRole.TECHNICAL_ANALYST, "late", "late thesis");
            } catch (InterruptedException ex) {
                techInterruptedAt.set(System.nanoTime());
                Thread.currentThread().interrupt();
                return null;
            }
        });

        BaseAgent sentiment = mock(BaseAgent.class);
        when(sentiment.analyze(any(AnalysisContext.class), any(Consumer.class))).thenAnswer(inv -> {
            sentimentStartedAt.set(System.nanoTime());
            Thread.sleep(Duration.ofMillis(80)); // 在 100ms 超时窗口内完成
            return AgentOutput.success(AgentRole.SENTIMENT_ANALYST, "ok", "thesis");
        });

        AgentFactory agentFactory = mock(AgentFactory.class);
        when(agentFactory.getAgent(AgentRole.TECHNICAL_ANALYST)).thenReturn(slowTech);
        when(agentFactory.getAgent(AgentRole.SENTIMENT_ANALYST)).thenReturn(sentiment);

        AgentScopePipelineExecutionStrategy strategy = strategy(
                agentFactory, mock(ExecutionEventPublisher.class), Duration.ofMillis(100));

        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-b3")
                .stockCode("600519")
                .targetRoles(List.of(
                        AgentRole.TECHNICAL_ANALYST.getCode(),
                        AgentRole.SENTIMENT_ANALYST.getCode()))
                .build();

        strategy.execute(context, message -> { });
        long returnedAt = System.nanoTime();

        assertTrue(techInterruptedAt.get() > 0L,
                "慢 Agent 必须在 supplemental runner 返回前被中断");
        assertTrue(sentimentStartedAt.get() > 0L,
                "舆情分析师必须与技术分析师进入同一个并行阶段");
        assertTrue(techInterruptedAt.get() <= returnedAt,
                "慢 Agent 的中断必须发生在 execute 返回之前");

        assertEquals("FAILED",
                context.getExecutionTrace().get(AgentRole.TECHNICAL_ANALYST).getStatus());
        assertEquals("COMPLETED",
                context.getExecutionTrace().get(AgentRole.SENTIMENT_ANALYST).getStatus());
    }

    private AgentScopePipelineExecutionStrategy strategy(
            AgentFactory agentFactory,
            ExecutionEventPublisher eventPublisher,
            Duration timeout) {
        SupplementalAgentProperties properties = new SupplementalAgentProperties();
        properties.setMaxConcurrency(2);
        properties.setTimeout(timeout);
        SupplementalAgentRunner runner = new SupplementalAgentRunner(
                properties, eventPublisher, new SimpleMeterRegistry());
        return new AgentScopePipelineExecutionStrategy(agentFactory, eventPublisher, runner);
    }
}
