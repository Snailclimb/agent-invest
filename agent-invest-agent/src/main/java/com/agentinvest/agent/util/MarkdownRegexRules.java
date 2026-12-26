package com.agentinvest.agent.util;

import java.util.regex.Pattern;

/**
 * Markdown 列表规范化共享正则规则。
 * 被 {@link MarkdownOutputNormalizer} 和 {@link StreamMarkdownNormalizer} 共用。
 */
final class MarkdownRegexRules {

    /** 半角 {@code 1)} 必须后跟空白避免误伤 {@code Step 1)Note}；全角 {@code 1）} 因中文场景常无空格，直接放行。 */
    static final Pattern ORDERED_LIST_HALFWIDTH_PAREN = Pattern.compile(
            "(?m)^(\\s*)(\\d+)\\)\\s+");

    static final Pattern ORDERED_LIST_FULLWIDTH_PAREN = Pattern.compile(
            "(?m)^(\\s*)(\\d+)\\uFF09\\s*");

    static final Pattern UNORDERED_LIST_BULLET = Pattern.compile(
            "(?m)^(\\s*)[·•∙][\\s\\u3000]+");

    static final Pattern STAR_BULLET = Pattern.compile(
            "(?m)^(\\s*)[*+]\\s+(?!\\*)");

    private MarkdownRegexRules() {
    }

    /** 把 {@code 1)} / {@code 1）} 等括号写法的有序列表项转换为标准的 {@code 1.} / {@code 2.}。 */
    static String normalizeOrderedListWithParens(String s) {
        s = ORDERED_LIST_HALFWIDTH_PAREN.matcher(s).replaceAll("$1$2. ");
        s = ORDERED_LIST_FULLWIDTH_PAREN.matcher(s).replaceAll("$1$2. ");
        return s;
    }

    static String normalizeUnorderedListBullet(String s) {
        return UNORDERED_LIST_BULLET.matcher(s).replaceAll("$1- ");
    }

    /**
     * 行首 {@code *} / {@code +} 转 {@code - }。负向断言 {@code (?!\\*)} 避开 {@code **bold**} 的开头。
     */
    static String normalizeStarBullet(String s) {
        return STAR_BULLET.matcher(s).replaceAll("$1- ");
    }
}
