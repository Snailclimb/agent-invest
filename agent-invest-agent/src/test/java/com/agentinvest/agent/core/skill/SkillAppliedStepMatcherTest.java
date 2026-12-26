package com.agentinvest.agent.core.skill;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SkillAppliedStepMatcherTest {

    // ==================== extractCandidateSteps ====================

    @Test
    void shouldExtractBoldPhrasesFromTargetSections() {
        String content = """
                # 格雷厄姆价值投资

                ## 分析步骤
                - 第一步：**安全边际**评估
                - 第二步：**财务健康检查**
                - **盈利稳定性**分析

                ## 核心原则
                **分散投资**是基础原则

                ## 其他章节
                **这个不应该被提取**
                """;

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(content);

        assertTrue(steps.contains("安全边际"));
        assertTrue(steps.contains("财务健康检查"));
        assertTrue(steps.contains("盈利稳定性"));
        assertTrue(steps.contains("分散投资"));
        assertFalse(steps.contains("这个不应该被提取"));
    }

    @Test
    void shouldExtractH3Headings() {
        String content = """
                # 技能
                ## 分析步骤
                ### 估值分析
                ### 风险评估
                """;

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(content);

        assertTrue(steps.contains("估值分析"));
        assertTrue(steps.contains("风险评估"));
    }

    @Test
    void shouldExtractNumberedItems() {
        String content = """
                # 技能
                ## 关键指标
                1. 市盈率分析
                2. 市净率评估
                3、净资产收益率

                ## 其他
                4. 这个不应被提取因为不在目标章节但编号项是全局的
                """;

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(content);

        assertTrue(steps.contains("市盈率分析"));
        assertTrue(steps.contains("市净率评估"));
        assertTrue(steps.contains("净资产收益率"));
        assertFalse(steps.contains("这个不应被提取因为不在目标章节但编号项是全局的"));
    }

    @Test
    void shouldExtractBoldFromNumberedItems() {
        String content = """
                ## 分析步骤
                1. **安全边际**计算
                2. **内在价值**估算
                """;

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(content);

        assertTrue(steps.contains("安全边际"));
        assertTrue(steps.contains("内在价值"));
    }

    @Test
    void shouldReturnEmptyForNullOrEmpty() {
        assertTrue(SkillAppliedStepMatcher.extractCandidateSteps(null).isEmpty());
        assertTrue(SkillAppliedStepMatcher.extractCandidateSteps("").isEmpty());
        assertTrue(SkillAppliedStepMatcher.extractCandidateSteps("   ").isEmpty());
    }

    @Test
    void shouldSkipShortCandidates() {
        String content = """
                ## 分析步骤
                **a**
                **安全边际**
                """;

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(content);
        assertFalse(steps.contains("a"));
        assertTrue(steps.contains("安全边际"));
    }

    @Test
    void shouldCapMaxCandidates() {
        StringBuilder sb = new StringBuilder("## 分析步骤\n");
        for (int i = 0; i < 50; i++) {
            sb.append("**候选步骤").append(i).append("号**\n");
        }

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(sb.toString());
        assertTrue(steps.size() <= 30);
    }

    @Test
    void shouldDeduplicate() {
        String content = """
                ## 分析步骤
                **安全边际**
                **安全边际**
                ### 安全边际
                """;

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(content);
        long count = steps.stream().filter(s -> s.equals("安全边际")).count();
        assertEquals(1, count);
    }

    // ==================== matchAppliedSteps ====================

    @Test
    void shouldMatchStepsInOutput() {
        List<String> candidates = List.of("安全边际", "财务健康检查", "盈利稳定性", "内在价值");
        String output = "通过安全边际分析，该股票当前价格低于内在价值。盈利稳定性良好。";

        List<String> matched = SkillAppliedStepMatcher.matchAppliedSteps(output, candidates);

        assertTrue(matched.contains("安全边际"));
        assertTrue(matched.contains("内在价值"));
        assertTrue(matched.contains("盈利稳定性"));
        assertFalse(matched.contains("财务健康检查"));
    }

    @Test
    void shouldMatchCaseInsensitive() {
        List<String> candidates = List.of("PE Ratio", "Margin of Safety");
        String output = "通过 pe ratio 分析和 margin of safety 评估";

        List<String> matched = SkillAppliedStepMatcher.matchAppliedSteps(output, candidates);

        assertEquals(2, matched.size());
    }

    @Test
    void shouldReturnEmptyForEmptyInput() {
        assertTrue(SkillAppliedStepMatcher.matchAppliedSteps(null, List.of("test")).isEmpty());
        assertTrue(SkillAppliedStepMatcher.matchAppliedSteps("", List.of("test")).isEmpty());
        assertTrue(SkillAppliedStepMatcher.matchAppliedSteps("output", null).isEmpty());
        assertTrue(SkillAppliedStepMatcher.matchAppliedSteps("output", List.of()).isEmpty());
    }

    // ==================== extractAndMatch (integration) ====================

    @Test
    void shouldExtractAndMatchInOneCall() {
        String skillContent = """
                # 格雷厄姆价值投资

                ## 分析步骤
                - **安全边际**评估
                - **财务健康检查**
                - **内在价值**估算

                ## 关键指标
                - **市盈率**
                - **市净率**
                """;
        String output = "经过安全边际分析和内在价值估算，建议买入。";

        List<String> applied = SkillAppliedStepMatcher.extractAndMatch(skillContent, output);

        assertTrue(applied.contains("安全边际"));
        assertTrue(applied.contains("内在价值"));
        assertFalse(applied.contains("财务健康检查"));
        assertFalse(applied.contains("市盈率"));
    }

    @Test
    void shouldHandleEnglishSections() {
        String content = """
                # Strategy
                ## Key Indicators
                **Revenue Growth**
                **Profit Margin**
                ## Analysis Steps
                **Discounted Cash Flow**
                """;

        List<String> steps = SkillAppliedStepMatcher.extractCandidateSteps(content);
        assertTrue(steps.contains("Revenue Growth"));
        assertTrue(steps.contains("Profit Margin"));
        assertTrue(steps.contains("Discounted Cash Flow"));
    }
}
