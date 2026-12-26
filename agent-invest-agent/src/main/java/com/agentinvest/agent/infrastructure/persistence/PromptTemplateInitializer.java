package com.agentinvest.agent.infrastructure.persistence;

import com.agentinvest.agent.application.prompt.PromptTemplateService;
import com.agentinvest.agent.application.prompt.PromptTemplateManager;
import com.agentinvest.agent.core.model.AgentRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 提示词模板初始化器
 *
 * 应用启动时将 resources/prompts/ 下的 .md 文件 seed 进数据库（幂等，已存在则跳过）。
 * 这是系统中唯一的权威默认模板来源。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PromptTemplateInitializer implements ApplicationRunner {

    private final PromptTemplateService promptTemplateService;

    private static final Map<String, PromptSeed> PROMPT_FILES;

    static {
        PROMPT_FILES = new LinkedHashMap<>();
        PROMPT_FILES.put(PromptTemplateManager.PORTFOLIO_EVIDENCE_CONTRACT,
                new PromptSeed("投资经理事实引用契约", "prompts/portfolio_evidence_contract.md"));
        PROMPT_FILES.put(PromptTemplateManager.DEBATER_OUTPUT_CONTRACT,
                new PromptSeed("辩手结构化输出契约", "prompts/debater_output_contract.md"));
        addRolePrompt(AgentRole.RESEARCHER, "prompts/researcher.md");
        addRolePrompt(AgentRole.TECHNICAL_ANALYST, "prompts/technical_analyst.md");
        addRolePrompt(AgentRole.SENTIMENT_ANALYST, "prompts/sentiment_analyst.md");
        addRolePrompt(AgentRole.PORTFOLIO_MANAGER, "prompts/portfolio_manager.md");
        PROMPT_FILES.put(
                PromptTemplateManager.PORTFOLIO_JUDGE,
                new PromptSeed("投资仲裁默认提示词", "prompts/portfolio_judge.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_INITIAL,
                new PromptSeed("辩手首轮默认提示词", "prompts/debater_initial.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_REBUTTAL,
                new PromptSeed("辩手反驳轮默认提示词", "prompts/debater_rebuttal.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_STANCE_BULLISH,
                new PromptSeed("看多辩手立场指令", "prompts/debater_stance_bullish.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_STANCE_BEARISH,
                new PromptSeed("看空辩手立场指令", "prompts/debater_stance_bearish.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_STANCE_NEUTRAL,
                new PromptSeed("中立辩手立场指令", "prompts/debater_stance_neutral.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_FRAMEWORK_FUNDAMENTAL,
                new PromptSeed("基本面辩论框架", "prompts/debater_framework_fundamental.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_FRAMEWORK_MACRO,
                new PromptSeed("宏观行业辩论框架", "prompts/debater_framework_macro.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.DEBATER_FRAMEWORK_TECHNICAL,
                new PromptSeed("技术资金辩论框架", "prompts/debater_framework_technical.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.RESEARCHER_TASK,
                new PromptSeed("研究员任务模板", "prompts/researcher_task.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.TECHNICAL_ANALYST_TASK,
                new PromptSeed("技术分析师任务模板", "prompts/technical_analyst_task.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.SENTIMENT_ANALYST_TASK,
                new PromptSeed("舆情分析师任务模板", "prompts/sentiment_analyst_task.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.TECHNICAL_ANALYST_CONTEXT,
                new PromptSeed("技术分析师上游上下文模板", "prompts/technical_analyst_context.md"));
        PROMPT_FILES.put(
                PromptTemplateManager.TOOL_RESULT_SECURITY,
                new PromptSeed("外部工具结果安全规则", "prompts/tool_result_security.md"));
    }

    static {
        PROMPT_FILES.put(PromptTemplateManager.SKILL_SINGLE_USAGE, new PromptSeed("单 Skill 使用说明", "prompts/skill_single_usage.md"));
        PROMPT_FILES.put(PromptTemplateManager.SKILL_MULTI_USAGE, new PromptSeed("多 Skill 使用说明", "prompts/skill_multi_usage.md"));
        PROMPT_FILES.put(PromptTemplateManager.DEBATER_INITIAL_TASK, new PromptSeed("辩手首轮任务", "prompts/debater_initial_task.md"));
        PROMPT_FILES.put(PromptTemplateManager.DEBATER_REBUTTAL_TASK, new PromptSeed("辩手反驳任务", "prompts/debater_rebuttal_task.md"));
    }

    @Override
    public void run(ApplicationArguments args) {
        PROMPT_FILES.forEach((templateKey, seed) -> {
            String content = readResource(seed.path());
            if (content != null) {
                promptTemplateService.initIfAbsent(templateKey, seed.name(), content);
            } else {
                throw new IllegalStateException("无法加载必需的 Prompt 模板: " + seed.path());
            }
        });
        log.info("prompt_template_initialized keys={}", PROMPT_FILES.keySet());
    }

    private static void addRolePrompt(AgentRole role, String path) {
        PROMPT_FILES.put(role.getCode(), new PromptSeed(role.getName() + "默认提示词", path));
    }

    private String readResource(String path) {
        try {
            ClassPathResource resource = new ClassPathResource(path);
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException ex) {
            log.warn("prompt_template_resource_not_found path={} message={}", path, ex.getMessage());
            return null;
        }
    }

    private record PromptSeed(String name, String path) {}
}
