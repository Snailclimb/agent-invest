package com.agentinvest.analysis;

import ch.qos.logback.classic.Level;
import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.core.model.AnalysisBudgetException;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.mcp.McpToolResolver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AnalysisFailureLoggingTest {
    static Stream<RuntimeException> failures() {
        return Stream.concat(Stream.concat(
                Arrays.stream(AnalysisCapacityException.Reason.values()).map(AnalysisCapacityException::new),
                Arrays.stream(AnalysisBudgetException.Reason.values()).map(AnalysisBudgetException::new)),
                Stream.of(new IllegalStateException("unexpected execution failure")));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void expectedStopsAreConciseAndUnexpectedFailuresKeepStack(RuntimeException failure) {
        verifyFailureLogging(failure, false);
    }

    @ParameterizedTest
    @MethodSource("failures")
    void persistenceFailureStillKeepsErrorStack(RuntimeException failure) {
        verifyFailureLogging(failure, true);
    }

    private void verifyFailureLogging(RuntimeException failure, boolean persistenceFails) {
        var engine = mock(AgentOrchestrator.class);
        var sessions = mock(AnalysisSessionDomainService.class);
        var executor = mock(AnalysisTaskExecutor.class);
        when(sessions.markRunning(any())).thenReturn(true);
        if (persistenceFails) {
            when(sessions.markFailed(any(), any())).thenThrow(new IllegalStateException("database unavailable"));
        } else {
            when(sessions.markFailed(any(), any())).thenReturn(true);
        }
        doThrow(failure).when(engine).execute(any());
        doAnswer(inv -> {
            if (failure instanceof AnalysisCapacityException capacity) {
                Consumer<AnalysisCapacityException> reject = inv.getArgument(2);
                reject.accept(capacity);
            } else {
                ((Runnable) inv.getArgument(1)).run();
            }
            return null;
        }).when(executor).submit(any(), any(), any(), any());
        var metrics = new SimpleMeterRegistry();
        try (var logs = new ScopedLogCapture(AnalysisExecutionService.class)) {
            var service = new AnalysisExecutionService(engine, sessions, new ExecutionEventPublisher(),
                    mock(MemoryStorePort.class), mock(McpToolResolver.class), executor,
                    new AnalysisBudgetProperties(), metrics);
            service.submit(new AnalysisSession(AnalysisContext.builder().sessionId("log-test").build()),
                    message -> {}, () -> {});
            boolean expected = failure instanceof AnalysisCapacityException || failure instanceof AnalysisBudgetException;
            assertThat(logs.appender.list.stream()
                    .filter(event -> event.getMessage().startsWith("analysis_execution_"))).singleElement()
                    .satisfies(event -> {
                        assertThat(event.getLevel()).isEqualTo(expected ? Level.WARN : Level.ERROR);
                        assertThat(event.getThrowableProxy() == null).isEqualTo(expected);
                        assertThat(event.getFormattedMessage()).contains("sessionId=log-test",
                                "failurePersisted=" + !persistenceFails);
                        if (expected) assertThat(event.getFormattedMessage()).contains("reason=ANALYSIS_");
                    });
            assertThat(logs.appender.list.stream()
                    .filter(event -> event.getMessage().startsWith("analysis_failure_persist_failed")))
                    .hasSize(persistenceFails ? 1 : 0)
                    .allSatisfy(event -> {
                        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                        assertThat(event.getThrowableProxy()).isNotNull();
                    });
        } finally {
            metrics.close();
        }
    }
}
