package com.agentinvest.agent.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 与前端 {@code markdownNormalize.js} 中 {@code normalizeMarkdownForRender} 语义对齐：终稿在服务端再整理一遍。
 * <p>
 * <strong>定位</strong>：在「模型不按 CommonMark 写」与「渲染器按规范解析」之间的适配层，属于工程折中；
 * 更优雅的长期方案是：提示词强约束、或输出 JSON/分节结构再映射到 UI，而不是无限扩展正则。
 * <p>
 * 仅对<strong>完整文本</strong>调用（如 finalAnswer）；流式增量请在客户端合并后处理。
 */
public final class MarkdownOutputNormalizer {

    /** 行首孤立 `|` 视为残缺表格的最小连续行数：单行很可能是误判，多行才转为列表。 */
    private static final int MALFORMED_TABLE_MIN_RUN = 2;

    private static final Pattern STANDALONE_BULLET_PATTERN = Pattern.compile(
            "^\\s*[-*+]\\s*$"
    );

    private static final Pattern STANDALONE_ORDERED_PATTERN = Pattern.compile(
            "^(\\s*)(\\d+)[.)]\\s*$"
    );

    private static final Pattern BLOCK_START_PATTERN = Pattern.compile(
            "^\\s*(#{1,6}\\s|[-*+]\\s+|\\d+[.)]\\s+|>\\s|```|\\|)"
    );

    private static final Pattern PIPE_LIKE_LINE = Pattern.compile(
            "^(\\s*)([-*+]\\s+)?\\|+\\s*(.*?)\\s*\\|*\\s*$"
    );

    private static final Pattern TABLE_SEPARATOR_LINE = Pattern.compile(
            "^\\s*\\|?\\s*:?-{3,}:?\\s*(?:\\|\\s*:?-{3,}:?\\s*)+\\|?\\s*$"
    );

    private MarkdownOutputNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw == null ? "" : raw;
        }
        String s = raw;
        s = normalizeFullwidthHashAndSpacesAfterHeadingMarks(s);
        s = normalizeAtxHeadings(s);
        s = normalizeOrderedListWithParens(s);
        s = normalizeUnorderedListBullet(s);
        s = normalizeStarBullet(s);
        s = normalizeDanglingListMarkers(s);
        s = normalizeMalformedTableLines(s);
        s = normalizeToolCallSummaryBullet(s);
        s = normalizeChineseBracketSections(s);
        s = normalizeCoreThesisTags(s);
        return s;
    }

    private static String normalizeFullwidthHashAndSpacesAfterHeadingMarks(String s) {
        s = s.replace("＃", "#");
        s = s.replaceAll("(#{2,6})[\\u3000\\uFEFF]+(?=\\S)", "$1 ");
        return s;
    }

    private static String normalizeAtxHeadings(String s) {
        s = s.replaceAll("(?m)^(#{2,6})([^\\s#\\n\\r][^\\n]*)", "$1 $2");
        s = s.replaceAll("([^\\n#])(#{2,6})([^\\s#\\n\\r][^\\n]*)", "$1\n\n$2 $3");
        s = s.replaceAll("([^\\n#])(#{1,6})(\\s+)", "$1\n\n$2$3");
        return s;
    }

    private static String normalizeOrderedListWithParens(String s) {
        return MarkdownRegexRules.normalizeOrderedListWithParens(s);
    }

    private static String normalizeUnorderedListBullet(String s) {
        return MarkdownRegexRules.normalizeUnorderedListBullet(s);
    }

    private static String normalizeStarBullet(String s) {
        return MarkdownRegexRules.normalizeStarBullet(s);
    }

    /**
     * 清理模型常见的"空列表项"：
     * <ul>
     *     <li>单独一行 {@code -} 多半是分隔符残留，删掉避免渲染成空 bullet。</li>
     *     <li>单独一行 {@code 1.} / {@code 2.} 通常是编号和正文被换断，尽量并到下一行。</li>
     * </ul>
     */
    private static String normalizeDanglingListMarkers(String s) {
        String[] lines = s.split("\n", -1);
        StringBuilder result = new StringBuilder();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];

            if (STANDALONE_BULLET_PATTERN.matcher(line).matches()) {
                appendBlankIfNeeded(result);
                continue;
            }

            Matcher ordered = STANDALONE_ORDERED_PATTERN.matcher(line);
            if (ordered.matches()) {
                int nextIndex = i + 1;
                while (nextIndex < lines.length && lines[nextIndex].trim().isEmpty()) {
                    nextIndex++;
                }

                if (nextIndex < lines.length
                        && !lines[nextIndex].trim().isEmpty()
                        && !STANDALONE_BULLET_PATTERN.matcher(lines[nextIndex]).matches()
                        && !STANDALONE_ORDERED_PATTERN.matcher(lines[nextIndex]).matches()
                        && !BLOCK_START_PATTERN.matcher(lines[nextIndex]).find()) {
                    result.append(ordered.group(1))
                            .append(ordered.group(2))
                            .append(". ")
                            .append(lines[nextIndex].trim());
                    if (nextIndex < lines.length - 1) {
                        result.append('\n');
                    }
                    i = nextIndex;
                } else {
                    appendBlankIfNeeded(result);
                }
                continue;
            }

            result.append(line);
            if (i < lines.length - 1) {
                result.append('\n');
            }
        }

        return result.toString();
    }

    private static void appendBlankIfNeeded(StringBuilder result) {
        int len = result.length();
        if (len == 0) {
            return;
        }
        if (result.charAt(len - 1) != '\n') {
            result.append('\n');
        } else if (len == 1 || result.charAt(len - 2) != '\n') {
            result.append('\n');
        }
    }

    /**
     * 处理"半残表格"：当模型输出 `|PE 16.76倍`、`- | 99.46 元 |` 这种缺少表头分隔线的内容时，
     * 渲染器无法识别为表格，会把 `|` 显示为普通字符。这里在确认所在块"不是真表格"后，把这些行转为列表项。
     * <p>判定为"非真表格"的简单启发：连续 ≥ {@link #MALFORMED_TABLE_MIN_RUN} 行匹配 {@link #PIPE_LIKE_LINE}
     * 或该连续段内已有列表符号，且该连续段内没有任何一行匹配 {@link #TABLE_SEPARATOR_LINE}。
     */
    private static String normalizeMalformedTableLines(String s) {
        String[] lines = s.split("\n", -1);
        boolean[] isPipeLike = new boolean[lines.length];
        boolean[] isSeparator = new boolean[lines.length];
        for (int i = 0; i < lines.length; i++) {
            isSeparator[i] = TABLE_SEPARATOR_LINE.matcher(lines[i]).matches();
            Matcher pipeMatcher = PIPE_LIKE_LINE.matcher(lines[i]);
            isPipeLike[i] = pipeMatcher.matches()
                    && !pipeMatcher.group(3).trim().isEmpty()
                    && !isSeparator[i];
        }
        StringBuilder result = new StringBuilder();
        int i = 0;
        while (i < lines.length) {
            if (isPipeLike[i]) {
                int runStart = i;
                int runEnd = i;
                boolean hasSeparator = false;
                boolean hasListMarker = false;
                while (runEnd < lines.length && (isPipeLike[runEnd] || isSeparator[runEnd])) {
                    if (isSeparator[runEnd]) {
                        hasSeparator = true;
                    }
                    if (isPipeLike[runEnd]) {
                        Matcher pipeMatcher = PIPE_LIKE_LINE.matcher(lines[runEnd]);
                        if (pipeMatcher.matches() && pipeMatcher.group(2) != null) {
                            hasListMarker = true;
                        }
                    }
                    runEnd++;
                }
                int runLength = runEnd - runStart;
                boolean shouldRewrite = !hasSeparator && (runLength >= MALFORMED_TABLE_MIN_RUN || hasListMarker);
                for (int j = runStart; j < runEnd; j++) {
                    if (shouldRewrite && isPipeLike[j]) {
                        result.append(formatPipeLikeLine(lines[j]));
                    } else {
                        result.append(lines[j]);
                    }
                    if (j < lines.length - 1) {
                        result.append('\n');
                    }
                }
                i = runEnd;
            } else {
                result.append(lines[i]);
                if (i < lines.length - 1) {
                    result.append('\n');
                }
                i++;
            }
        }
        return result.toString();
    }

    private static String formatPipeLikeLine(String line) {
        Matcher m = PIPE_LIKE_LINE.matcher(line);
        if (!m.matches()) {
            return line;
        }
        String indent = m.group(1) == null ? "" : m.group(1);
        String marker = m.group(2) == null ? "- " : m.group(2);
        String[] cells = m.group(3).split("\\|");
        StringBuilder text = new StringBuilder();
        for (String cell : cells) {
            String trimmed = cell.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(trimmed);
        }
        return text.isEmpty() ? "" : indent + marker + text;
    }

    private static String normalizeToolCallSummaryBullet(String s) {
        return s.replaceAll("(工具调用结果摘要)(-\\s+)(实时行情)([:：\\uFF1A]?)", "$1\n\n- $3$4");
    }

    private static String normalizeChineseBracketSections(String s) {
        return s.replaceAll("([^\\n\\s])(【)", "$1\n\n$2");
    }

    private static String normalizeCoreThesisTags(String s) {
        s = s.replaceAll("(?i)<\\s*core_thesis\\s*>", "### 核心论点\n\n");
        s = s.replaceAll("(?i)<\\s*/\\s*core_thesis\\s*>", "");
        return s;
    }
}
