package com.agentinvest.config;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.LlmInvocationTrace;
import com.agentinvest.agent.infrastructure.llm.AgentScopeHttpTransport;
import com.agentinvest.agent.infrastructure.llm.LLMSmartRoutingService;
import com.agentinvest.agent.infrastructure.llm.LlmResilienceDecorator;
import com.agentinvest.agent.infrastructure.llm.ResilientAgentScopeModel;
import com.agentinvest.security.OutboundHttpClientFactory;
import com.agentinvest.security.OutboundHttpSecurityProperties;
import com.agentinvest.security.OutboundUrlValidator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.springboot.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** 真实本地 HTTP → 生产 transport → AgentScope → 流式韧性，使用实际 YAML 的重试策略。 */
@Timeout(30)
class LlmHttpRetryIntegrationTest {

    private static final String DELTA = "data: {\"id\":\"test\",\"object\":\"chat.completion.chunk\","
            + "\"created\":1,\"model\":\"test\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"answer\"},"
            + "\"finish_reason\":null}]}\n\n";
    private static final String COMPLETE = DELTA + "data: [DONE]\n\n";
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private int status = 500;
    private boolean alwaysFail;
    private String truncatedBody;
    private String successBody = COMPLETE;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", this::respond);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void actualTransportUsageAndRetryAreCorrelatedIntoOneStockLogicalCall() {
        status = 503;
        successBody = DELTA + "data: {\"id\":\"test\",\"object\":\"chat.completion.chunk\","
                + "\"created\":1,\"model\":\"test\",\"choices\":[],\"usage\":{\"prompt_tokens\":10,"
                + "\"completion_tokens\":20,\"total_tokens\":30,"
                + "\"prompt_tokens_details\":{\"cached_tokens\":6,\"cache_write_tokens\":2},"
                + "\"completion_tokens_details\":{\"reasoning_tokens\":15}}}\n\n" + "data: [DONE]\n\n";
        withRegistry(registry -> {
            var recorder = mock(com.agentinvest.agent.core.port.LlmUsageRecorderPort.class);
            var context = com.agentinvest.agent.core.model.AnalysisContext.builder().userId(7L).sessionId("http-usage").build();
            var observed = new com.agentinvest.agent.infrastructure.agentscope.ObservedAnalysisModel(
                    new com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation(model(registry, "openai"), "openai", "test", false),
                    context, AgentRole.RESEARCHER,
                    com.agentinvest.agent.core.port.LlmUsageRecorderPort.InvocationKind.STOCK_ANALYSIS, recorder);
            assertThat(text(observed.stream(List.of(Msg.builder().role(MsgRole.USER).textContent("test").build()), null, null)
                    .collectList().block(Duration.ofSeconds(5)))).isEqualTo("answer");
            var captured = org.mockito.ArgumentCaptor.forClass(com.agentinvest.agent.core.port.LlmUsageRecorderPort.ModelInvocationRecordCommand.class);
            org.mockito.Mockito.verify(recorder).recordModelInvocation(captured.capture());
            assertThat(captured.getValue().attemptCount()).isEqualTo(2);
            assertThat(captured.getValue().failedAttemptCount()).isEqualTo(1);
            assertThat(captured.getValue().status()).isEqualTo("COMPLETED");
            assertThat(captured.getValue().providerUsage()).isEqualTo(
                    new com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage(10, 20, 6, 2, 15, 0));
            assertThat(requests).hasValue(2);
            org.mockito.Mockito.verifyNoMoreInteractions(recorder);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void sharedSessionBudgetLimitsRealHttpRetries(int limit) {
        status = 503;
        withRegistry(registry -> {
            var budget = new com.agentinvest.agent.core.model.AnalysisExecutionBudget(Duration.ofSeconds(10), limit, 5);
            var trace = new LlmInvocationTrace();
            if (limit == 1) {
                assertThatThrownBy(() -> stream(registry, "openai", trace, budget).blockLast(Duration.ofSeconds(5)))
                        .isInstanceOf(com.agentinvest.agent.core.model.AnalysisBudgetException.class);
                assertThat(budget.snapshot().failureCode()).isEqualTo("ANALYSIS_MODEL_BUDGET_EXHAUSTED");
            } else {
                assertThat(text(stream(registry, "openai", trace, budget).collectList().block(Duration.ofSeconds(5))))
                        .isEqualTo("answer");
                assertThat(budget.failureReason()).isNull();
            }
            assertThat(requests).hasValue(limit);
            assertThat(trace.attempts()).isEqualTo(limit);
            assertThat(budget.snapshot().modelCalls()).isEqualTo(limit);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503})
    void transientHttpFailureBeforeFirstResponseRecovers(int httpStatus) {
        status = httpStatus;
        withRegistry(registry -> {
            var trace = new LlmInvocationTrace();
            assertThat(text(stream(registry, "openai", trace).collectList().block(Duration.ofSeconds(10))))
                    .isEqualTo("answer");
            assertThat(requests).hasValue(2);
            assertThat(trace.attempts()).isEqualTo(2);
            assertThat(trace.failedAttempts()).isEqualTo(1);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 422})
    void permanentHttpFailuresNeverRetry(int httpStatus) {
        status = httpStatus;
        withRegistry(registry -> {
            assertThatThrownBy(() -> stream(registry, "openai", new LlmInvocationTrace())
                    .blockLast(Duration.ofSeconds(10))).isInstanceOf(RuntimeException.class);
            assertThat(requests).hasValue(1);
        });
    }

    @Test
    void prematureHttpBodyEndBeforeFirstModelResponseRecovers() {
        truncatedBody = ": keep-alive\n\n";
        withRegistry(registry -> {
            assertThat(text(stream(registry, "openai", new LlmInvocationTrace())
                    .collectList().block(Duration.ofSeconds(10)))).isEqualTo("answer");
            assertThat(requests).hasValue(2);
        });
    }

    @Test
    void prematureHttpBodyEndAfterDeltaKeepsPartialOutputWithoutRetry() {
        truncatedBody = DELTA;
        withRegistry(registry -> {
            List<ChatResponse> received = new ArrayList<>();
            assertThatThrownBy(() -> stream(registry, "openai", new LlmInvocationTrace())
                    .doOnNext(received::add).blockLast(Duration.ofSeconds(10)))
                    .isInstanceOf(RuntimeException.class);
            assertThat(text(received)).isEqualTo("answer");
            assertThat(requests).hasValue(1);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"openai", "new-critical"})
    void realHttpRetryStillHonorsRegisteredAndNewProviderAttemptLimits(String provider) {
        status = 503;
        alwaysFail = true;
        withRegistry(registry -> {
            var trace = new LlmInvocationTrace();
            assertThatThrownBy(() -> stream(registry, provider, trace).blockLast(Duration.ofSeconds(10)))
                    .isInstanceOf(RuntimeException.class);
            int expected = "openai".equals(provider) ? 3 : 2;
            assertThat(requests).hasValue(expected);
            assertThat(trace.attempts()).isEqualTo(expected);
            assertThat(trace.failedAttempts()).isEqualTo(expected);
        });
    }

    private Flux<ChatResponse> stream(RetryRegistry registry, String provider, LlmInvocationTrace trace) {
        return stream(registry, provider, trace, null);
    }

    private Flux<ChatResponse> stream(RetryRegistry registry, String provider, LlmInvocationTrace trace,
                                      com.agentinvest.agent.core.model.AnalysisExecutionBudget budget) {
        var model = model(registry, provider);
        if (budget != null) model = model.withBudget(budget);
        return model.stream(List.of(Msg.builder().role(MsgRole.USER).textContent("test").build()), null, null)
                .contextWrite(context -> context.put(LlmInvocationTrace.class, trace));
    }

    private ResilientAgentScopeModel model(RetryRegistry registry, String provider) {
        var security = new OutboundHttpSecurityProperties();
        security.setAllowLoopback(true); // 仅此测试对象放行本地假 Provider，生产配置不变。
        var validator = new OutboundUrlValidator(security);
        var raw = OpenAIChatModel.builder().apiKey("test-only").modelName("test")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                .httpTransport(new AgentScopeHttpTransport(new OutboundHttpClientFactory(validator), validator))
                .stream(true).build();
        var decorator = new LlmResilienceDecorator(CircuitBreakerRegistry.ofDefaults(), registry,
                BulkheadRegistry.ofDefaults(), RateLimiterRegistry.ofDefaults());
        return new ResilientAgentScopeModel(raw, provider, AgentRole.RESEARCHER, decorator,
                mock(LLMSmartRoutingService.class));
    }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            boolean fail = requests.incrementAndGet() == 1 || alwaysFail;
            if (fail && truncatedBody != null) {
                byte[] bytes = truncatedBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                // 声明比实际正文更长，确保真实 HTTP 客户端报截断，不能用合法 EOF 冒充异常。
                exchange.sendResponseHeaders(200, bytes.length + 100);
                exchange.getResponseBody().write(bytes);
                exchange.getResponseBody().flush();
                return;
            }
            String body = fail ? "{\"error\":{\"message\":\"test failure\",\"type\":\"test\"}}" : successBody;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", fail ? "application/json" : "text/event-stream");
            exchange.sendResponseHeaders(fail ? status : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private String text(List<ChatResponse> responses) {
        return responses.stream().flatMap(response -> response.getContent().stream())
                .filter(TextBlock.class::isInstance).map(TextBlock.class::cast)
                .map(TextBlock::getText).reduce("", String::concat);
    }

    private void withRegistry(Consumer<RetryRegistry> action) {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(RetryAutoConfiguration.class))
                // 仅压缩等待时间；异常判定、配置选择、maxAttempts 全部来自生产 YAML。
                .withPropertyValues("resilience4j.retry.configs.llm-default.wait-duration=5ms",
                        "resilience4j.retry.configs.llm-critical.wait-duration=5ms")
                .withInitializer(context -> {
                    try {
                        new YamlPropertySourceLoader().load("actual-app", new ClassPathResource("application.yml"))
                                .forEach(source -> context.getEnvironment().getPropertySources().addLast(source));
                    } catch (IOException ex) { throw new IllegalStateException(ex); }
                }).run(context -> {
                    assertThat(context).hasNotFailed();
                    action.accept(context.getBean(RetryRegistry.class));
                });
    }
}
