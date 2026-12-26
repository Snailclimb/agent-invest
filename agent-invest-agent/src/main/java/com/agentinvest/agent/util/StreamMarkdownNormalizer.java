package com.agentinvest.agent.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 流式 Markdown 规范化器，维护跨 chunk 的上下文状态。
 * <p>
 * 每次 Agent 执行创建独立实例；与 {@link MarkdownOutputNormalizer}（完整文本一次性处理）互补。
 * <p>
 * <strong>设计原则</strong>：流式只做"幂等且无需跨多行判定"的轻量修复。需要前后多行上下文的规则
 * （如残缺表格识别、整段重排）一律放在 {@link MarkdownOutputNormalizer}，避免误伤。
 */
public class StreamMarkdownNormalizer {

    private boolean lastEndsWithNewline = true;

    private static final Pattern BLOCK_START_PATTERN = Pattern.compile(
            "^\\s*(#{1,6}(?=[^#\\s]|\\s)|[-*+]\\s|\\d+\\.\\s|>\\s|```|【)"
    );

    private static final Pattern HEADING_NO_SPACE_PATTERN = Pattern.compile(
            "^(#{1,6})([^\\s#\\n\\r])"
    );

    private static final Pattern MID_TEXT_HEADING_PATTERN = Pattern.compile(
            "([^\\n#])(#{2,6})([^\\s#\\n\\r])"
    );

    /** Requires sentence-ending punctuation before the list marker to avoid false positives like "some-word - desc". */
    private static final Pattern UNORDERED_LIST_NO_NEWLINE_PATTERN = Pattern.compile(
            "([。；;！!？?\\.](?:\\s*))([-*+])\\s+"
    );

    private static final Pattern ORDERED_LIST_NO_NEWLINE_PATTERN = Pattern.compile(
            "([。；;！!？?\\.])(?:\\s*)(\\d+\\.)\\s+"
    );

    public String normalizeChunk(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }

        String result = chunk;

        if (!lastEndsWithNewline && BLOCK_START_PATTERN.matcher(result).find()) {
            result = "\n\n" + result;
        }

        result = result.replace("＃", "#");

        Matcher headingMatcher = HEADING_NO_SPACE_PATTERN.matcher(result);
        if (headingMatcher.find()) {
            result = headingMatcher.replaceFirst("$1 $2");
        }

        Matcher midHeadingMatcher = MID_TEXT_HEADING_PATTERN.matcher(result);
        if (midHeadingMatcher.find()) {
            result = midHeadingMatcher.replaceAll("$1\n\n$2 $3");
        }

        Matcher unorderedMatcher = UNORDERED_LIST_NO_NEWLINE_PATTERN.matcher(result);
        if (unorderedMatcher.find()) {
            result = unorderedMatcher.replaceAll("$1\n\n$2 ");
        }
        Matcher orderedMatcher = ORDERED_LIST_NO_NEWLINE_PATTERN.matcher(result);
        if (orderedMatcher.find()) {
            result = orderedMatcher.replaceAll("$1\n\n$2 ");
        }

        result = MarkdownRegexRules.normalizeOrderedListWithParens(result);
        result = MarkdownRegexRules.normalizeUnorderedListBullet(result);
        result = MarkdownRegexRules.normalizeStarBullet(result);

        lastEndsWithNewline = result.endsWith("\n");

        return result;
    }

    public void reset() {
        lastEndsWithNewline = true;
    }
}
