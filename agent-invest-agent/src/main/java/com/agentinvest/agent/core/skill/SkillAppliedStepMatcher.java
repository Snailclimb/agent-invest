package com.agentinvest.agent.core.skill;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 Skill Markdown 内容中提取候选步骤/指标短语，并在 Agent 输出中做关键词匹配。
 * <p>
 * 只做辅助参考，不作为质量判断依据。
 * <p>
 * 提取规则：
 * <ul>
 *   <li>## 分析步骤 / ## 关键指标 / ## 风险识别 等章节下的加粗短语（{@code **...**}）</li>
 *   <li>目标章节下的编号项：{@code 1. xxx} / {@code 1、xxx} 中的短语</li>
 *   <li>三级标题：{@code ### xxx} 中的标题文本</li>
 * </ul>
 * 匹配规则：输出文本（忽略大小写）包含候选短语即为匹配。
 */
public final class SkillAppliedStepMatcher {

    private SkillAppliedStepMatcher() {}

    /**
     * 需要从这些章节标题下方提取候选步骤。
     * 匹配时不区分大小写，支持中英文标题。
     */
    private static final Set<String> TARGET_SECTIONS = Set.of(
            "分析步骤", "关键指标", "风险识别", "核心原则",
            "analysis steps", "key indicators", "risk identification", "core principles"
    );

    /**
     * 匹配 Markdown 加粗短语 {@code **xxx**}
     */
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*(.+?)\\*\\*");

    /**
     * 匹配三级标题 {@code ### xxx}
     */
    private static final Pattern H3_PATTERN = Pattern.compile("^###\\s+(.+)$", Pattern.MULTILINE);

    /**
     * 匹配编号项：{@code 1. xxx} 或 {@code 1、xxx}
     */
    private static final Pattern NUMBERED_ITEM_PATTERN = Pattern.compile("^\\s*\\d+[.、]\\s*(.+)$", Pattern.MULTILINE);

    /**
     * 匹配二级标题行 {@code ## xxx}
     */
    private static final Pattern H2_PATTERN = Pattern.compile("^##\\s+(.+)$", Pattern.MULTILINE);

    /**
     * 候选短语最小长度（过短的短语误匹配率高）
     */
    private static final int MIN_CANDIDATE_LENGTH = 2;

    /**
     * 最大候选短语数量（防止过多误匹配）
     */
    private static final int MAX_CANDIDATES = 30;

    /**
     * 从 Skill 内容中提取候选步骤短语
     *
     * @param skillContent Skill 的 Markdown 内容
     * @return 去重后的候选短语列表
     */
    public static List<String> extractCandidateSteps(String skillContent) {
        if (skillContent == null || skillContent.isBlank()) {
            return List.of();
        }

        Set<String> candidates = new LinkedHashSet<>();

        // 1. 从目标章节中提取加粗短语
        extractFromTargetSections(skillContent, candidates);

        // 2. 从三级标题中提取
        Matcher h3Matcher = H3_PATTERN.matcher(skillContent);
        while (h3Matcher.find()) {
            addCandidate(candidates, h3Matcher.group(1).trim());
        }

        if (candidates.size() > MAX_CANDIDATES) {
            return candidates.stream().limit(MAX_CANDIDATES).toList();
        }
        return List.copyOf(candidates);
    }

    /**
     * 将候选短语与 Agent 输出做关键词匹配
     *
     * @param output     Agent 的完整输出文本
     * @param candidates 从 Skill 内容中提取的候选短语
     * @return 输出中实际出现的候选短语列表
     */
    public static List<String> matchAppliedSteps(String output, List<String> candidates) {
        if (output == null || output.isBlank() || candidates == null || candidates.isEmpty()) {
            return List.of();
        }

        String normalizedOutput = output.toLowerCase(Locale.ROOT);
        List<String> matched = new ArrayList<>();

        for (String candidate : candidates) {
            if (normalizedOutput.contains(candidate.toLowerCase(Locale.ROOT))) {
                matched.add(candidate);
            }
        }
        return matched;
    }

    /**
     * 一步到位：从 Skill 内容提取候选步骤，然后在 Agent 输出中匹配
     *
     * @param skillContent Skill 的 Markdown 内容
     * @param output       Agent 的完整输出文本
     * @return 输出中实际出现的步骤短语列表
     */
    public static List<String> extractAndMatch(String skillContent, String output) {
        List<String> candidates = extractCandidateSteps(skillContent);
        return matchAppliedSteps(output, candidates);
    }

    // ==================== 内部方法 ====================

    /**
     * 从目标章节（分析步骤、关键指标、风险识别等）下方的内容中提取加粗短语
     */
    private static void extractFromTargetSections(String content, Set<String> candidates) {
        // 按二级标题分割内容
        String[] sections = H2_PATTERN.split(content);

        // 需要重新扫描以确定每个章节的标题
        Matcher h2Matcher = H2_PATTERN.matcher(content);
        List<String> headings = new ArrayList<>();
        while (h2Matcher.find()) {
            headings.add(h2Matcher.group(1).trim());
        }

        // sections[0] 是第一个 ## 之前的内容，后续 sections[i] 对应 headings[i-1]
        for (int i = 0; i < headings.size() && i + 1 < sections.length; i++) {
            String heading = headings.get(i);
            if (!isTargetSection(heading)) {
                continue;
            }
            String sectionContent = sections[i + 1];

            // 提取该章节下的加粗短语
            Matcher boldMatcher = BOLD_PATTERN.matcher(sectionContent);
            while (boldMatcher.find()) {
                addCandidate(candidates, boldMatcher.group(1).trim());
            }
            extractNumberedItems(sectionContent, candidates);
        }
    }

    private static boolean isTargetSection(String heading) {
        String lower = heading.toLowerCase(Locale.ROOT);
        return TARGET_SECTIONS.stream().anyMatch(lower::contains);
    }

    private static void addCandidate(Set<String> candidates, String text) {
        if (text == null || text.length() < MIN_CANDIDATE_LENGTH) {
            return;
        }
        // 清理 Markdown 格式残留
        String cleaned = text.replaceAll("[`*_~#>|]", "").trim();
        if (cleaned.length() >= MIN_CANDIDATE_LENGTH && !cleaned.isBlank()) {
            candidates.add(cleaned);
        }
    }

    private static void extractNumberedItems(String sectionContent, Set<String> candidates) {
        Matcher numberedMatcher = NUMBERED_ITEM_PATTERN.matcher(sectionContent);
        while (numberedMatcher.find()) {
            String item = numberedMatcher.group(1).trim();
            Matcher boldInItem = BOLD_PATTERN.matcher(item);
            if (boldInItem.find()) {
                addCandidate(candidates, boldInItem.group(1).trim());
            } else {
                String shortItem = item.length() > 20 ? item.substring(0, 20) : item;
                addCandidate(candidates, shortItem.trim());
            }
        }
    }
}
