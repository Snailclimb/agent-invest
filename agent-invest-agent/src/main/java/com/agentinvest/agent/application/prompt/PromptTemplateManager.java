package com.agentinvest.agent.application.prompt;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.PromptTemplate;
import com.agentinvest.agent.core.port.AgentPromptProviderPort;
import com.agentinvest.agent.exception.PromptTemplateException;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 提示词模板管理器
 *
 * 单一职责：从数据库读取当前激活的提示词模板。
 * 默认模板由 PromptTemplateInitializer 在启动时写入，保证 DB 始终有数据。
 * 用户可通过 PromptTemplateController API 创建新版本实现动态覆盖。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PromptTemplateManager implements AgentPromptProviderPort {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}");

    public static final String PORTFOLIO_EVIDENCE_CONTRACT = "PORTFOLIO_EVIDENCE_CONTRACT";
    public static final String PORTFOLIO_JUDGE = "PORTFOLIO_JUDGE";
    public static final String DEBATER_OUTPUT_CONTRACT = "DEBATER_OUTPUT_CONTRACT";
    public static final String DEBATER_INITIAL = "DEBATER_INITIAL";
    public static final String DEBATER_REBUTTAL = "DEBATER_REBUTTAL";
    public static final String DEBATER_STANCE_BULLISH = "DEBATER_STANCE_BULLISH";
    public static final String DEBATER_STANCE_BEARISH = "DEBATER_STANCE_BEARISH";
    public static final String DEBATER_STANCE_NEUTRAL = "DEBATER_STANCE_NEUTRAL";
    public static final String DEBATER_FRAMEWORK_FUNDAMENTAL = "DEBATER_FRAMEWORK_FUNDAMENTAL";
    public static final String DEBATER_FRAMEWORK_MACRO = "DEBATER_FRAMEWORK_MACRO";
    public static final String DEBATER_FRAMEWORK_TECHNICAL = "DEBATER_FRAMEWORK_TECHNICAL";
    public static final String RESEARCHER_TASK = "RESEARCHER_TASK";
    public static final String TECHNICAL_ANALYST_TASK = "TECHNICAL_ANALYST_TASK";
    public static final String SENTIMENT_ANALYST_TASK = "SENTIMENT_ANALYST_TASK";
    public static final String TECHNICAL_ANALYST_CONTEXT = "TECHNICAL_ANALYST_CONTEXT";
    public static final String SKILL_SINGLE_USAGE = "SKILL_SINGLE_USAGE";
    public static final String SKILL_MULTI_USAGE = "SKILL_MULTI_USAGE";
    public static final String DEBATER_INITIAL_TASK = "DEBATER_INITIAL_TASK";
    public static final String DEBATER_REBUTTAL_TASK = "DEBATER_REBUTTAL_TASK";
    public static final String TOOL_RESULT_SECURITY = "TOOL_RESULT_SECURITY";

    private final PromptTemplateService promptTemplateService;

    public void freeze(AnalysisContext context) {
        Set<String> keys = new TreeSet<>();
        for (AgentRole role : AgentRole.values()) keys.add(role.getCode());
        for (java.lang.reflect.Field field : PromptTemplateManager.class.getFields()) {
            if (field.getType() == String.class && java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                try { keys.add((String) field.get(null)); }
                catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            }
        }
        context.getExecutionAudit().freeze(promptTemplateService.freezeTemplates(keys));
    }

    @Override
    public String getPrompt(AgentRole role, AnalysisContext context) {
        return getPrompt(role.getCode(), context);
    }

    public String getPrompt(String key, AnalysisContext context) {
        if (context == null) return getPrompt(key);
        PromptTemplate selected = context.getExecutionAudit().template(key,
                () -> promptTemplateService.getActiveTemplate(key));
        if (selected == null || selected.content() == null || selected.content().isBlank())
            throw new PromptTemplateException(key, "未找到本次执行的提示词模板");
        return selected.content();
    }

    /**
     * 获取指定角色当前激活的提示词模板内容。
     *
     * @param role Agent 角色
     * @return 模板内容
     * @throws BusinessException 若 DB 中无该角色的激活模板（正常启动后不应发生）
     */
    public String getPrompt(AgentRole role) {
        return getPrompt(role.getCode());
    }

    /**
     * 获取非角色型的可运营模板，例如辩论仲裁和辩手轮次模板。
     */
    public String getPrompt(String templateKey) {
        PromptTemplate active = promptTemplateService.getActiveTemplate(templateKey);
        if (active == null || active.content() == null || active.content().isBlank()) {
            throw new PromptTemplateException(templateKey, "未找到激活的提示词模板，请检查初始化状态");
        }
        return active.content();
    }

    /**
     * 渲染数据库中的可运营模板。变量值只做字面替换，避免把 Prompt 内容当作表达式执行。
     */
    public String renderPrompt(String templateKey, Map<String, String> variables) {
        return render(getPrompt(templateKey), templateKey, variables);
    }

    public String renderPrompt(String templateKey, Map<String, String> variables, AnalysisContext context) {
        return render(getPrompt(templateKey, context), templateKey, variables);
    }

    private String render(String template, String templateKey, Map<String, String> variables) {
        PromptPlaceholderValidator.validate(templateKey, template);
        Map<String, String> safeVariables = variables == null ? Map.of() : variables;
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder rendered = new StringBuilder(template.length());
        Set<String> unresolved = new TreeSet<>();
        while (matcher.find()) {
            String key = matcher.group(1);
            if (!safeVariables.containsKey(key)) {
                unresolved.add(key);
                matcher.appendReplacement(rendered, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            String value = safeVariables.get(key) != null ? safeVariables.get(key) : "";
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(rendered);
        // 模板已在替换前校验；变量值是字面数据，不能再次扫描其中的 JSON 或花括号。
        if (!unresolved.isEmpty()) {
            throw new PromptTemplateException(templateKey,
                    "存在未解析的占位符: " + String.join(", ", unresolved));
        }
        return rendered.toString();
    }
}
