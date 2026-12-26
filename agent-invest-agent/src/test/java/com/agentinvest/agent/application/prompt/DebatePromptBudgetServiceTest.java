package com.agentinvest.agent.application.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DebatePromptBudgetServiceTest {

    @Test
    void renderWithinBudgetPreservesTemplateInstructionsAndCapsCombinedInput() {
        PromptTemplateManager templateManager = mock(PromptTemplateManager.class);
        when(templateManager.renderPrompt(eq(PromptTemplateManager.DEBATER_REBUTTAL), anyMap()))
                .thenAnswer(invocation -> {
                    Map<String, String> variables = invocation.getArgument(1);
                    return """
                            # 固定角色说明
                            %s
                            %s
                            %s
                            %s
                            %s
                            %s
                            # 输出格式
                            必须输出 stance、confidence、core_argument。
                            """.formatted(
                            variables.get("framework_section"),
                            variables.get("research_data"),
                            variables.get("memory_section"),
                            variables.get("skill_section"),
                            variables.get("stance_instruction"),
                            variables.get("opponents_section"));
                });
        ContextCompressionService compressionService = new ContextCompressionService();
        DebatePromptBudgetService service =
                new DebatePromptBudgetService(templateManager, compressionService);
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("framework_section", "# 分析框架\n基本面优先");
        variables.put("research_data", "研究数据。".repeat(1600));
        variables.put("memory_section", "历史记忆。".repeat(800));
        variables.put("skill_section", "分析技能。".repeat(800));
        variables.put("stance_instruction", "# 立场指令\n保持看多立场");
        variables.put("opponents_section", "其他辩手观点。".repeat(1200));
        String userPrompt = "请分析贵州茅台。";

        String systemPrompt = service.renderWithinBudget(
                PromptTemplateManager.DEBATER_REBUTTAL,
                variables,
                userPrompt,
                1000);

        assertThat(compressionService.estimateTokens(systemPrompt + "\n\n" + userPrompt))
                .isLessThanOrEqualTo(1000);
        assertThat(systemPrompt).contains("# 固定角色说明");
        assertThat(systemPrompt).contains("# 输出格式");
        assertThat(systemPrompt).contains("研究数据");
        assertThat(systemPrompt.length()).isLessThan(
                String.join("", variables.values()).length());
    }

    @Test
    void renderWithinBudgetKeepsSmallSectionsWithoutTruncation() {
        PromptTemplateManager templateManager = mock(PromptTemplateManager.class);
        when(templateManager.renderPrompt(eq(PromptTemplateManager.DEBATER_INITIAL), anyMap()))
                .thenAnswer(invocation -> {
                    Map<String, String> variables = invocation.getArgument(1);
                    return String.join("|", variables.values()) + "|固定输出要求";
                });
        DebatePromptBudgetService service = new DebatePromptBudgetService(
                templateManager, new ContextCompressionService());
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("framework_section", "基本面");
        variables.put("research_data", "研究数据");
        variables.put("memory_section", "历史记忆");
        variables.put("skill_section", "技能摘要");
        variables.put("stance_instruction", "保持中立");
        variables.put("opponents_section", "");

        String rendered = service.renderWithinBudget(
                PromptTemplateManager.DEBATER_INITIAL,
                variables,
                "分析目标股票",
                1000);

        assertThat(rendered).contains(
                "基本面", "研究数据", "历史记忆", "技能摘要", "保持中立", "固定输出要求");
    }

    @Test
    void renderWithinBudgetTrimsAgainWhenRenderedTemplateExpandsASection() {
        PromptTemplateManager templateManager = mock(PromptTemplateManager.class);
        when(templateManager.renderPrompt(eq(PromptTemplateManager.DEBATER_INITIAL), anyMap()))
                .thenAnswer(invocation -> {
                    Map<String, String> variables = invocation.getArgument(1);
                    String research = variables.get("research_data");
                    return "固定要求|" + research + "|" + research;
                });
        ContextCompressionService compressionService = new ContextCompressionService();
        DebatePromptBudgetService service =
                new DebatePromptBudgetService(templateManager, compressionService);
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("framework_section", "");
        variables.put("research_data", "研究数据。".repeat(1000));
        variables.put("memory_section", "");
        variables.put("skill_section", "");
        variables.put("stance_instruction", "");
        variables.put("opponents_section", "");

        String rendered = service.renderWithinBudget(
                PromptTemplateManager.DEBATER_INITIAL,
                variables,
                "分析目标股票",
                1000);

        assertThat(compressionService.estimateTokens(rendered + "\n\n分析目标股票"))
                .isLessThanOrEqualTo(1000);
    }

    @Test
    void renderWithinBudgetRejectsTemplateWhoseFixedInstructionsAlreadyExceedLimit() {
        PromptTemplateManager templateManager = mock(PromptTemplateManager.class);
        when(templateManager.renderPrompt(eq(PromptTemplateManager.DEBATER_INITIAL), anyMap()))
                .thenReturn("固定指令。".repeat(500));
        DebatePromptBudgetService service = new DebatePromptBudgetService(
                templateManager, new ContextCompressionService());

        assertThatThrownBy(() -> service.renderWithinBudget(
                PromptTemplateManager.DEBATER_INITIAL,
                Map.of(),
                "分析目标股票",
                1000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("固定提示词");
    }
}
