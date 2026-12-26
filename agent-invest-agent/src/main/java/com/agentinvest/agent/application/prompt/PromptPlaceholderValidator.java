package com.agentinvest.agent.application.prompt;

import com.agentinvest.agent.exception.PromptTemplateException;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Validates operational prompt placeholders before a template can become active. */
final class PromptPlaceholderValidator {

    private static final Pattern TOKEN = Pattern.compile("\\{\\{([^{}]*)}}");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_.-]+");
    private static final Map<String, Set<String>> ALLOWED = Map.ofEntries(
            Map.entry(PromptTemplateManager.PORTFOLIO_EVIDENCE_CONTRACT, Set.of("quote_evidence", "missing_roles")),
            Map.entry(PromptTemplateManager.PORTFOLIO_JUDGE, Set.of(
                    "action_options", "debate_history", "degradation_section", "freshness_section",
                    "memory_section", "position_section", "recommendation_constraint", "research_data",
                    "stop_loss_rule")),
            Map.entry(PromptTemplateManager.DEBATER_INITIAL, Set.of(
                    "framework_section", "memory_section", "research_data", "skill_section", "stance_instruction")),
            Map.entry(PromptTemplateManager.DEBATER_REBUTTAL, Set.of(
                    "framework_section", "memory_section", "opponents_section", "research_data", "skill_section")),
            Map.entry(PromptTemplateManager.RESEARCHER_TASK, Set.of(
                    "stock_description", "stock_code", "user_query_section")),
            Map.entry(PromptTemplateManager.TECHNICAL_ANALYST_TASK, Set.of(
                    "stock_description", "stock_code", "user_query_section")),
            Map.entry(PromptTemplateManager.SENTIMENT_ANALYST_TASK, Set.of(
                    "stock_description", "stock_code", "user_query_section")),
            Map.entry(PromptTemplateManager.TECHNICAL_ANALYST_CONTEXT, Set.of(
                    "researcher_context_section")),
            Map.entry(PromptTemplateManager.TOOL_RESULT_SECURITY, Set.of()),
            Map.entry(PromptTemplateManager.DEBATER_INITIAL_TASK, Set.of("stock_description")),
            Map.entry(PromptTemplateManager.DEBATER_REBUTTAL_TASK, Set.of("stock_description")));

    private PromptPlaceholderValidator() {
    }

    static void validate(String templateKey, String content) {
        if (content == null || content.isBlank()) {
            throw new PromptTemplateException(templateKey, "模板内容不能为空");
        }
        Set<String> allowed = ALLOWED.getOrDefault(templateKey, Set.of());
        Set<String> found = new LinkedHashSet<>();
        Matcher matcher = TOKEN.matcher(content);
        StringBuffer withoutTokens = new StringBuffer();
        while (matcher.find()) {
            String key = matcher.group(1).trim();
            if (!KEY.matcher(key).matches()) {
                throw new PromptTemplateException(templateKey, "占位符格式非法: " + matcher.group());
            }
            if (!allowed.contains(key)) {
                throw new PromptTemplateException(templateKey, "不支持的占位符: " + key);
            }
            found.add(key);
            matcher.appendReplacement(withoutTokens, "");
        }
        matcher.appendTail(withoutTokens);
        if (withoutTokens.indexOf("{{") >= 0 || withoutTokens.indexOf("}}") >= 0) {
            throw new PromptTemplateException(templateKey, "占位符括号不完整");
        }
        Set<String> missing = new LinkedHashSet<>(allowed);
        missing.removeAll(found);
        if (!missing.isEmpty()) {
            throw new PromptTemplateException(templateKey,
                    "缺少必需占位符: " + String.join(", ", missing));
        }
    }
}
