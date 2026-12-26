package com.agentinvest.agent.core.model;

import com.agentinvest.common.util.SensitiveTextSanitizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Per-execution evidence. Raw templates stay in memory; exported values are sanitized and bounded. */
public final class ExecutionAudit {
    private final Instant capturedAt = Instant.now();
    private final Map<String, PromptTemplate> templates = new LinkedHashMap<>();
    private final Map<String, Object> evidence = new LinkedHashMap<>();
    private final Set<String> incomplete = new LinkedHashSet<>();
    private final Object durationLock = new Object();
    private final Map<String, Long> durations = new LinkedHashMap<>();
    private boolean frozen;

    public synchronized void freeze(Map<String, PromptTemplate> selected) {
        if (frozen) return;
        templates.putAll(selected);
        frozen = true;
    }

    public synchronized PromptTemplate template(String key, Supplier<PromptTemplate> loader) {
        if (!templates.containsKey(key)) {
            // Dynamic template names are pinned on first resolution; built-ins are frozen upfront.
            templates.put(key, loader.get());
        }
        PromptTemplate template = templates.get(key);
        if (template != null) {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("version", template.version());
            value.put("content", text(template.content(), 32768));
            evidence.put("prompt:" + key, Collections.unmodifiableMap(value));
        }
        return template;
    }

    public synchronized Map<String, Object> text(String content, int limit) {
        var clean = SensitiveTextSanitizer.sanitize(content, limit);
        if (clean.truncated()) incomplete.add("CONTENT_TRUNCATED");
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("text", clean.text());
        value.put("sha256", clean.sha256());
        value.put("truncated", clean.truncated());
        value.put("hashBasis", "SANITIZED_CONTENT");
        return Collections.unmodifiableMap(value);
    }

    public synchronized void captureText(String key, String value) {
        if (evidence.size() >= 256 && !evidence.containsKey(key)) {
            incomplete.add("EVIDENCE_LIMIT");
            return;
        }
        evidence.put(key, text(value, 32768));
    }

    public synchronized void incomplete(String reason) { incomplete.add(reason); }

    public Scope stage(String name) { return new Scope(name); }
    public final class Scope implements AutoCloseable {
        private final String name;
        private final long started = System.nanoTime();
        private boolean closed;
        private Scope(String name) { this.name = name; }
        @Override public void close() {
            synchronized (durationLock) {
                if (!closed) {
                    durations.merge(name, Math.max(0, System.nanoTime() - started), Long::sum);
                    closed = true;
                }
            }
        }
    }

    public Map<String, Long> durationsNanos() {
        synchronized (durationLock) {
            return Map.copyOf(durations);
        }
    }

    public Map<String, Object> snapshot(AnalysisContext context) {
        // 不在 audit 锁内读取 context：工具写入持有 context 锁后会调用 incomplete。
        List<ToolEvidenceSnapshot> toolEvidence = context.getToolEvidenceSnapshots();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schemaVersion", 1);
        result.put("capturedAt", capturedAt.toString());
        String revision = System.getProperty("agentinvest.build.revision", System.getenv().getOrDefault("APP_BUILD_REVISION", "UNKNOWN"));
        result.put("codeVersion", revision.matches("[A-Za-z0-9._-]{1,100}") ? revision : "UNKNOWN");
        result.put("modelSelectionPolicy", context.getFrozenProviderIds() == null ? "FIRST_RESOLUTION" : "EXECUTION_START");
        result.put("mode", context.getAnalysisMode());
        result.put("strategyId", context.getStrategyId());
        result.put("requestedRoles", context.getTargetRoles() == null ? List.of() : List.copyOf(context.getTargetRoles()));
        var skillMetadata = context.getAvailableSkillSnapshots();
        result.put("skillMetadata", skillMetadata == null ? List.of() : new ArrayList<>(skillMetadata));
        if (context.getDebateConfig() != null) {
            result.put("debateMode", context.getDebateConfig().mode());
            result.put("debateRounds", context.getDebateConfig().rounds());
            result.put("debateMaxInputTokens", context.getDebateConfig().maxInputTokensPerDebater());
        }
        result.put("executedRoles", context.getExecutionTrace().keySet().stream().map(AgentRole::getCode).sorted().toList());
        result.put("executionBudget", context.getExecutionBudget() == null ? null : context.getExecutionBudget().snapshot());
        result.put("toolEvidenceField", "analysis_session.tool_evidence");
        result.put("stageNanos", durationsNanos());
        Set<String> reasons = captureAuditState(result);
        if (context.getFrozenProviderIds() == null) reasons.add("MODELS_NOT_FROZEN");
        if ("UNKNOWN".equals(result.get("codeVersion"))) reasons.add("CODE_VERSION_UNKNOWN");
        if (toolEvidence.stream()
                .anyMatch(e -> Boolean.TRUE.equals(e.getInputTruncated()) || Boolean.TRUE.equals(e.getOutputTruncated()))) reasons.add("TOOL_EVIDENCE_TRUNCATED");
        result.put("incompleteReasons", new ArrayList<>(reasons));
        result.put("complete", reasons.isEmpty());
        result.put("replaySupported", false);
        return result;
    }

    private synchronized Set<String> captureAuditState(Map<String, Object> result) {
        // evidence 的嵌套值在写入时已不可变；导出顶层 Map 可独立修改。
        result.put("evidence", new LinkedHashMap<>(evidence));
        Set<String> reasons = new LinkedHashSet<>(incomplete);
        if (!frozen) reasons.add("PROMPTS_NOT_FROZEN");
        return reasons;
    }
}
