package com.agentinvest.agent.application.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.agentinvest.agent.core.model.PromptTemplate;
import com.agentinvest.agent.exception.PromptTemplateException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptTemplateManagerTest {

    @Test
    void renderPromptLoadsOperationalTemplateByKeyAndReplacesVariables() {
        PromptTemplateService service = mock(PromptTemplateService.class);
        when(service.getActiveTemplate("PORTFOLIO_JUDGE"))
                .thenReturn(new PromptTemplate(
                        1L,
                        "PORTFOLIO_JUDGE",
                        1,
                        "judge",
                        "{{action_options}}{{debate_history}}{{degradation_section}}{{freshness_section}}"
                                + "{{memory_section}}{{position_section}}{{recommendation_constraint}}"
                                + "{{research_data}}{{stop_loss_rule}}",
                        null,
                        true,
                        null,
                        null));

        String rendered = new PromptTemplateManager(service).renderPrompt(
                "PORTFOLIO_JUDGE",
                Map.of(
                        "action_options", "动作",
                        "debate_history", "辩论",
                        "degradation_section", "降级",
                        "freshness_section", "时效",
                        "memory_section", "记忆",
                        "position_section", "持仓",
                        "recommendation_constraint", "约束",
                        "research_data", "研究",
                        "stop_loss_rule", "止损"));

        assertThat(rendered).isEqualTo("动作辩论降级时效记忆持仓约束研究止损");
    }

    @Test
    void rejectsUnresolvedPlaceholdersAfterRendering() {
        PromptTemplateService service = mock(PromptTemplateService.class);
        when(service.getActiveTemplate("DEBATER_INITIAL"))
                .thenReturn(new PromptTemplate(
                        2L,
                        "DEBATER_INITIAL",
                        1,
                        "initial",
                        "{{framework_section}}{{memory_section}}{{research_data}}{{skill_section}}{{stance_instruction}}",
                        null,
                        true,
                        null,
                        null));

        PromptTemplateManager manager = new PromptTemplateManager(service);

        assertThatThrownBy(() -> manager.renderPrompt(
                "DEBATER_INITIAL", Map.of(
                        "framework_section", "框架",
                        "memory_section", "记忆",
                        "research_data", "数据",
                        "skill_section", "技能")))
                .isInstanceOf(PromptTemplateException.class)
                .hasMessageContaining("stance_instruction");
    }

    @Test
    void rendersTechnicalAnalystTaskFromOperationalTemplate() {
        PromptTemplateService service = mock(PromptTemplateService.class);
        when(service.getActiveTemplate(PromptTemplateManager.TECHNICAL_ANALYST_TASK))
                .thenReturn(new PromptTemplate(
                        3L,
                        PromptTemplateManager.TECHNICAL_ANALYST_TASK,
                        1,
                        "technical task",
                        "分析 {{stock_description}}\\n{{user_query_section}}\\n代码={{stock_code}}",
                        null,
                        true,
                        null,
                        null));

        String rendered = new PromptTemplateManager(service).renderPrompt(
                PromptTemplateManager.TECHNICAL_ANALYST_TASK,
                Map.of(
                        "stock_description", "贵州茅台（600519）",
                        "stock_code", "600519",
                        "user_query_section", "用户问题：还能买吗"));

        assertThat(rendered)
                .contains("贵州茅台（600519）")
                .contains("用户问题：还能买吗")
                .contains("代码=600519")
                .doesNotContain("{{");
    }
    @Test
    void treatsNestedJsonAndPlaceholderLikeVariableContentAsLiteralData() {
        PromptTemplateService service = mock(PromptTemplateService.class);
        when(service.getActiveTemplate(PromptTemplateManager.PORTFOLIO_EVIDENCE_CONTRACT))
                .thenReturn(new PromptTemplate(9L, PromptTemplateManager.PORTFOLIO_EVIDENCE_CONTRACT,
                        1, "contract", "{{quote_evidence}}|{{missing_roles}}", null, true, null, null));
        String data = "[{\"values\":{\"price\":94.77}}] {{not_a_template}} $1 \\";
        assertThat(new PromptTemplateManager(service).renderPrompt(
                PromptTemplateManager.PORTFOLIO_EVIDENCE_CONTRACT,
                Map.of("quote_evidence", data, "missing_roles", ""))).isEqualTo(data + "|");
    }
}
