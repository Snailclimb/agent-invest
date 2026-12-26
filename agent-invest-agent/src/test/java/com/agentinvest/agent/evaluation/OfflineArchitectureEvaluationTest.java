package com.agentinvest.agent.evaluation;

import com.agentinvest.agent.application.AgentFactory;
import com.agentinvest.agent.application.AnalysisExecutionContract;
import com.agentinvest.agent.application.ExecutionEventPublisher;
import com.agentinvest.agent.application.prompt.DebatePromptBudgetService;
import com.agentinvest.agent.application.prompt.PromptTemplateManager;
import com.agentinvest.agent.core.agent.BaseAgent;
import com.agentinvest.agent.core.model.*;
import com.agentinvest.agent.core.model.debate.*;
import com.agentinvest.agent.infrastructure.agentscope.*;
import com.agentinvest.agent.infrastructure.agentscope.react.AgentScopePipelineExecutionStrategy;
import com.agentinvest.agent.infrastructure.llm.LLMProviderManager;
import com.agentinvest.agent.infrastructure.llm.LlmUsageLogService;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual production strategy orchestration with synthetic model/agent/tool boundaries; no Spring or network. */
class OfflineArchitectureEvaluationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String RESPONSE = "<stance>NEUTRAL</stance><confidence>0.5</confidence>"
            + "<core_argument>离线夹具输出，仅验证编排，不构成投资判断</core_argument>";

    @Test
    @SuppressWarnings("unchecked")
    void runFrozenMatrixWithoutExternalServices(@TempDir Path temporary) throws Exception {
        String input = System.getProperty("agentinvest.evaluation.input");
        List<Map<String, Object>> runs = input == null ? smokeMatrix()
                : JSON.readValue(Files.readString(Path.of(input)), List.class);
        var results = new ArrayList<Map<String, Object>>();
        Set<String> namespaces = new HashSet<>();
        for (var request : runs) {
            assertThat(namespaces.add((String) request.get("memoryNamespace"))).isTrue();
            results.add(execute(request));
        }
        assertThat(results).hasSize(runs.size());
        assertThat(results).allSatisfy(row -> {
            assertThat(row.get("externalModelCalls")).isEqualTo(0);
            assertThat(row.get("executionKind")).isEqualTo("OFFLINE_ORCHESTRATION");
        });
        if (input == null) {
            assertThat(results).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("COMPLETED"));
            assertThat(results.stream().map(row -> (Integer) row.get("calls")).toList()).containsExactly(1, 4, 8);
        }
        Path output = Path.of(System.getProperty("agentinvest.evaluation.output", temporary.resolve("raw.jsonl").toString()));
        Files.writeString(output, results.stream().map(JSON::writeValueAsString).collect(java.util.stream.Collectors.joining("\n", "", "\n")));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(Map<String, Object> request) {
        var configuration = (Map<String, Object>) request.get("configuration");
        assertThat(configuration.get("executionKind")).isEqualTo("OFFLINE_ORCHESTRATION");
        assertThat(configuration.get("model")).isEqualTo("fixture-local");
        assertThat(configuration.get("memoryPolicy")).isEqualTo("DISABLED");
        var data = (Map<String, Object>) request.get("input");
        assertThat(data).doesNotContainKeys("memory", "futurePrices");
        String frozenInput = JSON.writeValueAsString(data);
        String group = (String) request.get("group");
        var calls = new CopyOnWriteArrayList<Map<String, Object>>();
        var tools = new CopyOnWriteArrayList<Map<String, Object>>();
        var roleModels = new ConcurrentHashMap<AgentRole, Model>();
        var context = AnalysisContext.builder().sessionId((String) request.get("runId"))
                .stockCode((String) data.get("symbol")).analysisMode(group.equals("debate") ? "DEBATE" : "PIPELINE")
                .targetRoles(group.equals("single") ? List.of("RESEARCHER") : List.of())
                .executionBudget(new AnalysisExecutionBudget(Duration.ofSeconds(20), 40, 40)).build();
        var factory = mock(AgentFactory.class);
        for (AgentRole role : List.of(AgentRole.RESEARCHER, AgentRole.TECHNICAL_ANALYST, AgentRole.SENTIMENT_ANALYST, AgentRole.PORTFOLIO_MANAGER)) {
            var agent = mock(BaseAgent.class);
            when(factory.getAgent(role)).thenReturn(agent);
            when(agent.analyze(any(), any())).thenAnswer(inv -> {
                if (((List<String>) data.getOrDefault("missingRoles", List.of())).contains(role.getCode()))
                    return AgentOutput.failure(role, "FIXTURE_MISSING_ROLE");
                for (String tool : (List<String>) data.get("tools")) {
                    context.getExecutionBudget().reserveToolCalls(1);
                    var failure = (Map<String, Object>) data.get("toolFailure");
                    boolean failed = failure != null && tool.equals(failure.get("tool"));
                    tools.add(Map.of("role", role.getCode(), "tool", tool, "status", failed ? "FAILED" : "COMPLETED", "inputHash", request.get("inputHash")));
                    if (failed) return AgentOutput.failure(role, "FIXTURE_TOOL_FAILURE");
                }
                var model = roleModels.computeIfAbsent(role, r -> model(r, request, calls));
                String output = model.stream(List.of(Msg.builder().role(MsgRole.USER)
                        .textContent(frozenInput + "\nUpstream=" + context.getCoreTheses()).build()), null, null)
                        .map(response -> ((TextBlock) response.getContent().getFirst()).getText()).blockLast();
                return AgentOutput.success(role, output, output);
            });
        }
        var events = new ExecutionEventPublisher();
        var runner = new SupplementalAgentRunner(new SupplementalAgentProperties(), events, new SimpleMeterRegistry());
        long started = System.nanoTime();
        String error = null;
        try {
            switch (group) {
                case "single" -> {
                    context.addAgentOutput(AgentRole.RESEARCHER, factory.getAgent(AgentRole.RESEARCHER).analyze(context, ignored -> {}));
                }
                case "pipeline" -> new AgentScopePipelineExecutionStrategy(factory, events, runner).execute(context, ignored -> {});
                case "debate" -> {
                    var providers = mock(LLMProviderManager.class);
                    when(providers.getModelByProviderId(anyString(), any())).thenAnswer(inv ->
                            roleModels.computeIfAbsent(inv.getArgument(1), r -> model(r, request, calls)));
                    when(providers.getModelNameByProviderId(anyString())).thenReturn("fixture-local");
                    var prompts = mock(PromptTemplateManager.class);
                    when(prompts.getPrompt(anyString(), any(AnalysisContext.class))).thenReturn("Offline fixture contract\n" + frozenInput);
                    var promptBudget = mock(DebatePromptBudgetService.class);
                    when(promptBudget.renderWithinBudget(any(), any(), any(), anyInt(), any(AnalysisContext.class))).thenReturn("Offline fixture system\n" + frozenInput);
                    context.setDebateConfig(new DebateConfig("AUTO", 1, List.of(
                            Map.of("providerId", "fixture-local", "label", "slot-1"),
                            Map.of("providerId", "fixture-local", "label", "slot-2")), 4000));
                    new DebateExecutionStrategy(factory, events, providers, prompts, mock(LlmUsageLogService.class),
                            runner, new DebaterOutputParser(), promptBudget).execute(context, ignored -> {});
                }
                default -> throw new IllegalArgumentException("Unknown architecture");
            }
            AnalysisExecutionContract.validateResult(context);
        } catch (RuntimeException failure) {
            error = failure.getClass().getSimpleName();
        } finally {
            context.getExecutionBudget().finish();
        }
        var row = new LinkedHashMap<String, Object>();
        for (String key : List.of("caseId", "group", "repeat", "datasetHash", "inputHash", "configurationHash", "configuration", "runId", "memoryNamespace")) row.put(key, request.get(key));
        row.put("executionKind", "OFFLINE_ORCHESTRATION");
        row.put("model", "fixture-local");
        row.put("externalModelCalls", 0);
        row.put("status", error == null ? "COMPLETED" : "FAILED");
        row.put("failureType", error);
        var finalRole = group.equals("single") ? AgentRole.RESEARCHER : AgentRole.PORTFOLIO_MANAGER;
        var output = context.getAgentOutputs().get(finalRole);
        row.put("output", output == null || output.getFullOutput() == null ? "" : output.getFullOutput());
        row.put("partialOutputs", context.getAgentOutputs().entrySet().stream().filter(e -> e.getValue().getFullOutput() != null)
                .collect(java.util.stream.Collectors.toMap(e -> e.getKey().getCode(), e -> e.getValue().getFullOutput())));
        row.put("calls", calls.size()); row.put("callRecords", calls); row.put("toolRecords", tools);
        row.put("inputTokens", null); row.put("outputTokens", null); row.put("cost", null);
        row.put("usageComplete", false); row.put("currency", "CNY"); row.put("humanScore", null);
        row.put("elapsedMs", (System.nanoTime() - started) / 1_000_000d);
        return row;
    }

    private Model model(AgentRole role, Map<String, Object> request, List<Map<String, Object>> calls) {
        var model = mock(Model.class);
        when(model.getModelName()).thenReturn("fixture-local");
        when(model.stream(any(), any(), any())).thenAnswer(inv -> Flux.defer(() -> {
            long started = System.nanoTime();
            return Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text(RESPONSE).build())).build())
                    .doOnComplete(() -> calls.add(Map.of("role", role.getCode(), "model", "fixture-local",
                            "status", "COMPLETED", "outputCharacters", RESPONSE.length(), "inputHash", request.get("inputHash"),
                            "elapsedMs", (System.nanoTime() - started) / 1_000_000d)));
        }));
        return model;
    }

    private List<Map<String, Object>> smokeMatrix() {
        var data = new LinkedHashMap<String, Object>();
        data.put("symbol", "SYNTHETIC"); data.put("tools", List.of("quote", "news", "technical"));
        data.put("missingRoles", List.of());
        var config = Map.of("executionKind", "OFFLINE_ORCHESTRATION", "model", "fixture-local", "memoryPolicy", "DISABLED");
        var runs = new ArrayList<Map<String, Object>>();
        for (String group : List.of("single", "pipeline", "debate")) {
            var request = new LinkedHashMap<String, Object>();
            request.put("caseId", "smoke"); request.put("group", group); request.put("repeat", 0);
            request.put("runId", group); request.put("memoryNamespace", group); request.put("configuration", config);
            request.put("input", data); request.put("inputHash", "smoke-input");
            runs.add(request);
        }
        return runs;
    }
}
