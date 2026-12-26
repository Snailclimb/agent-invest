package com.agentinvest.agent.application.prompt;

import java.util.LinkedHashMap;
import com.agentinvest.agent.core.model.AnalysisContext;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Renders debate prompts within the configured combined system/user input budget.
 *
 * <p>The operational template, framework and stance instructions are retained in full. Variable
 * context is allocated by value: research data first, then the latest opponent arguments, memory
 * and skill summaries.
 */
@Service
@RequiredArgsConstructor
public class DebatePromptBudgetService {

    private static final List<BudgetRule> BUDGET_RULES = List.of(
            new BudgetRule("research_data", 55),
            new BudgetRule("opponents_section", 25),
            new BudgetRule("memory_section", 12),
            new BudgetRule("skill_section", 8));

    private final PromptTemplateManager promptTemplateManager;
    private final ContextCompressionService compressionService;

    public String renderWithinBudget(
            String templateKey,
            Map<String, String> variables,
            String userPrompt,
            int maxInputTokens) {
        return renderWithinBudget(templateKey, variables, userPrompt, maxInputTokens, null);
    }

    public String renderWithinBudget(String templateKey, Map<String, String> variables,
            String userPrompt, int maxInputTokens, AnalysisContext context) {
        Map<String, String> source = variables == null
                ? Map.of()
                : new LinkedHashMap<>(variables);
        Map<String, String> budgeted = new LinkedHashMap<>(source);
        BUDGET_RULES.forEach(rule -> budgeted.put(rule.variable(), ""));

        String basePrompt = render(templateKey, budgeted, context);
        int baseTokens = estimateCombinedTokens(basePrompt, userPrompt);
        if (baseTokens > maxInputTokens) {
            throw new IllegalArgumentException(
                    "辩手固定提示词已超过输入上限，请提高 maxInputTokensPerDebater 或精简模板");
        }

        int availableTokens = maxInputTokens - baseTokens;
        Map<String, Integer> allocations = allocateTokens(source, availableTokens);
        for (BudgetRule rule : BUDGET_RULES) {
            String value = source.getOrDefault(rule.variable(), "");
            int allocation = allocations.getOrDefault(rule.variable(), 0);
            budgeted.put(rule.variable(), compressionService.truncateToTokenLimit(value, allocation));
        }

        String rendered = render(templateKey, budgeted, context);
        if (estimateCombinedTokens(rendered, userPrompt) > maxInputTokens) {
            rendered = trimLowestPrioritySections(
                    templateKey, budgeted, userPrompt, maxInputTokens, context);
        }
        return rendered;
    }

    private Map<String, Integer> allocateTokens(Map<String, String> source, int availableTokens) {
        Map<String, Integer> requested = new LinkedHashMap<>();
        Map<String, Integer> allocations = new LinkedHashMap<>();
        int allocated = 0;
        for (BudgetRule rule : BUDGET_RULES) {
            int sectionTokens = compressionService.estimateTokens(
                    source.getOrDefault(rule.variable(), ""));
            requested.put(rule.variable(), sectionTokens);
            int weightedShare = availableTokens * rule.weightPercent() / 100;
            int sectionAllocation = Math.min(sectionTokens, weightedShare);
            allocations.put(rule.variable(), sectionAllocation);
            allocated += sectionAllocation;
        }

        int remaining = Math.max(availableTokens - allocated, 0);
        for (BudgetRule rule : BUDGET_RULES) {
            if (remaining == 0) {
                break;
            }
            int current = allocations.get(rule.variable());
            int unmet = Math.max(requested.get(rule.variable()) - current, 0);
            int extra = Math.min(unmet, remaining);
            allocations.put(rule.variable(), current + extra);
            remaining -= extra;
        }
        return allocations;
    }

    private String trimLowestPrioritySections(
            String templateKey,
            Map<String, String> budgeted,
            String userPrompt,
            int maxInputTokens, AnalysisContext context) {
        for (int index = BUDGET_RULES.size() - 1; index >= 0; index--) {
            BudgetRule rule = BUDGET_RULES.get(index);
            String value = budgeted.getOrDefault(rule.variable(), "");
            while (!value.isEmpty()) {
                int overflow = estimateCombinedTokens(
                        render(templateKey, budgeted, context),
                        userPrompt) - maxInputTokens;
                if (overflow <= 0) {
                    return render(templateKey, budgeted, context);
                }
                int currentTokens = compressionService.estimateTokens(value);
                value = compressionService.truncateToTokenLimit(
                        value, Math.max(currentTokens - overflow - 1, 0));
                budgeted.put(rule.variable(), value);
            }
        }
        return render(templateKey, budgeted, context);
    }

    private String render(String key, Map<String, String> values, AnalysisContext context) {
        return context == null ? promptTemplateManager.renderPrompt(key, values)
                : promptTemplateManager.renderPrompt(key, values, context);
    }

    private int estimateCombinedTokens(String systemPrompt, String userPrompt) {
        return compressionService.estimateTokens(
                (systemPrompt == null ? "" : systemPrompt)
                        + "\n\n"
                        + (userPrompt == null ? "" : userPrompt));
    }

    private record BudgetRule(String variable, int weightPercent) {}
}
