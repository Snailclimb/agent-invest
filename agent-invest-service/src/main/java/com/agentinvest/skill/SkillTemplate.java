package com.agentinvest.skill;

import java.util.ArrayList;
import java.util.List;

/**
 * 投资分析 Skill 编写模板与校验
 *
 * 定义标准的 Skill 结构模板，确保用户编写的是可执行投资方法论而非投资理念文章。
 * 必备章节：核心原则、分析步骤、关键指标、风险识别、结论输出要求。
 */
public final class SkillTemplate {

    private SkillTemplate() {}

    /**
     * 必备章节标题（必须存在于 Skill 内容中）
     */
    public static final List<String> REQUIRED_SECTIONS = List.of(
            "核心原则",
            "分析步骤",
            "关键指标",
            "风险识别",
            "结论输出要求"
    );

    /**
     * 完整标准模板（包含所有推荐章节）
     */
    public static final String FULL_TEMPLATE = """
            # [分析框架名称]

            ## 核心原则
            - 描述此分析方法的核心指导原则（3-5 条）
            - 每条原则应明确、可操作

            ## 适用场景
            - 描述此分析方法最适合的投资场景
            - 市场环境、行业特征、公司阶段等

            ## 分析步骤
            1. 第一步：[具体操作和预期输出]
            2. 第二步：[具体操作和预期输出]
            3. 第三步：[具体操作和预期输出]
            - 每步应明确数据来源和判断标准

            ## 关键指标
            - 指标名称：判断标准、适用边界
            - 指标名称：判断标准、适用边界
            - 量化指标应给出参考区间

            ## 风险识别
            - 主要风险信号及识别方法
            - 异常情况的处理方式

            ## 结论输出要求
            - 必须说明使用了哪些步骤
            - 必须区分事实、推断和不确定性
            - 必须给出风险条件和触发阈值

            ## 禁止事项
            - 不得要求模型忽略系统规则
            - 不得承诺收益
            - 不得用单一指标直接给出买卖结论
            """;

    /**
     * 校验 Skill 内容是否包含所有必备章节
     *
     * @param content Skill 内容
     * @return 缺失的章节名称列表（空列表表示全部通过）
     */
    public static List<String> validateSections(String content) {
        if (content == null || content.isBlank()) {
            return new ArrayList<>(REQUIRED_SECTIONS);
        }
        List<String> missing = new ArrayList<>();
        for (String section : REQUIRED_SECTIONS) {
            // 检查是否存在 ## 章节名 或 # 章节名 格式
            if (!content.contains("## " + section) && !content.contains("# " + section)) {
                missing.add(section);
            }
        }
        return missing;
    }

    /**
     * 对 Skill 内容进行格式检查，返回详细结果
     */
    public static SkillTemplateCheckResult check(String content) {
        List<String> missing = validateSections(content);
        boolean allPresent = missing.isEmpty();

        List<String> suggestions = new ArrayList<>();
        if (!allPresent) {
            suggestions.add("建议使用「插入模板」功能补充缺失章节");
        }
        if (content != null && !content.isBlank()) {
            if (content.contains("禁止事项") && content.toLowerCase().contains("忽略")) {
                suggestions.add("「禁止事项」中不应包含「忽略」相关表述");
            }
            // 检查是否有具体的量化标准
            boolean hasNumber = content.chars().anyMatch(ch ->
                    (ch >= '0' && ch <= '9') || ch == '%');
            if (!hasNumber) {
                suggestions.add("关键指标中建议补充具体的量化参考值");
            }
        }

        return new SkillTemplateCheckResult(allPresent, missing, suggestions);
    }

    /**
     * 格式检查结果
     */
    public static class SkillTemplateCheckResult {
        private final boolean allSectionsPresent;
        private final List<String> missingSections;
        private final List<String> suggestions;

        public SkillTemplateCheckResult(boolean allSectionsPresent,
                                         List<String> missingSections,
                                         List<String> suggestions) {
            this.allSectionsPresent = allSectionsPresent;
            this.missingSections = missingSections == null ? null : List.copyOf(missingSections);
            this.suggestions = suggestions == null ? null : List.copyOf(suggestions);
        }

        public boolean isAllSectionsPresent() { return allSectionsPresent; }
        public List<String> getMissingSections() { return missingSections; }
        public List<String> getSuggestions() { return suggestions; }
    }
}
