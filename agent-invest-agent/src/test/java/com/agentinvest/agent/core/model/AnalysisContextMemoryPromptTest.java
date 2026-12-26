package com.agentinvest.agent.core.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁住 AnalysisContext.formatMemoryForPrompt() 的注入层安全上限。
 *
 * 保存层 MemoryConfigService.sanitize() 允许 maxKeyFacts 最大 100、summaryMaxLength 最大 2000,
 * 但 prompt 注入层必须用更紧的硬上限(MEMORY_PROMPT_MAX_FACTS / MEMORY_PROMPT_MAX_SUMMARY_LENGTH)
 * 防止上下文溢出。这两层边界一旦被改混,会让前端"配 100 条事实"的设置真实生效,撑爆 prompt。
 */
class AnalysisContextMemoryPromptTest {

    private static final String STOCK_CODE = "600519";

    @Test
    void formatMemoryForPrompt_capsFactsAtPromptSafetyLimitEvenWhenMoreProvided() {
        AnalysisContext context = contextWithFacts(50);
        String prompt = context.formatMemoryForPrompt();

        assertNotNull(prompt);
        long bulletCount = prompt.lines().filter(l -> l.startsWith("- ")).count();
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS, bulletCount);
    }

    @Test
    void formatMemoryForPrompt_capsSummaryAtPromptSafetyLimitEvenWhenLongerProvided() {
        AnalysisContext context = contextWithSummary(2000);
        String prompt = context.formatMemoryForPrompt();

        assertNotNull(prompt);
        String summary = extractSummary(prompt);
        assertTrue(summary.length() <= AnalysisContext.MEMORY_PROMPT_MAX_SUMMARY_LENGTH,
                "summary should not exceed prompt safety limit, actual=" + summary.length());
    }

    @Test
    void formatMemoryForPrompt_truncatesSummaryWithEllipsis() {
        AnalysisContext context = contextWithSummary(1200);
        String prompt = context.formatMemoryForPrompt();

        String summary = extractSummary(prompt);
        assertTrue(summary.endsWith("..."), "summary should be truncated with ellipsis, got tail=" + tail(summary));
        // 1000 字符上限 - 3 个字符留给 "..." = 997 字符原文
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_SUMMARY_LENGTH, summary.length());
    }

    @Test
    void formatMemoryForPrompt_truncatesEachFactWithEllipsis() {
        String longFact = "f".repeat(300);
        AnalysisContext context = AnalysisContext.builder()
                .stockCode(STOCK_CODE)
                .recalledFacts(new ArrayList<>(List.of(longFact)))
                .build();

        String prompt = context.formatMemoryForPrompt();

        String factLine = prompt.lines().filter(l -> l.startsWith("- ")).findFirst().orElseThrow();
        // 单条 fact 长度上限 MEMORY_PROMPT_MAX_FACT_LENGTH = 150,末尾带 "..."
        assertEquals("- ".length() + AnalysisContext.MEMORY_PROMPT_MAX_FACT_LENGTH, factLine.length());
        assertTrue(factLine.endsWith("..."));
    }

    @Test
    void formatMemoryForPrompt_skipsBlankFacts() {
        AnalysisContext context = AnalysisContext.builder()
                .stockCode(STOCK_CODE)
                .recalledFacts(new ArrayList<>(List.of("有效事实", "  ", "")))
                .build();

        String prompt = context.formatMemoryForPrompt();

        long bulletCount = prompt.lines().filter(l -> l.startsWith("- ")).count();
        assertEquals(1, bulletCount);
    }

    @Test
    void formatMemoryForPrompt_returnsNullWhenNothingToInject() {
        AnalysisContext context = AnalysisContext.builder()
                .stockCode(STOCK_CODE)
                .build();
        assertNull(context.formatMemoryForPrompt());
    }

    @Test
    void formatMemoryForPrompt_handlesSummaryOnlyOrFactsOnly() {
        AnalysisContext summaryOnly = contextWithSummary(100);
        String sPrompt = summaryOnly.formatMemoryForPrompt();
        assertNotNull(sPrompt);
        assertTrue(sPrompt.contains("### 历史观点摘录"));
        assertFalse(sPrompt.contains("### 历史模型观点"));

        AnalysisContext factsOnly = contextWithFacts(3);
        String fPrompt = factsOnly.formatMemoryForPrompt();
        assertNotNull(fPrompt);
        assertTrue(fPrompt.contains("### 历史模型观点"));
        assertFalse(fPrompt.contains("### 历史观点摘录"));
    }

    @Test
    void memoryPromptSafetyConstants_areBelowPersistedConfigMax() {
        // 守住两层边界:prompt 安全上限必须严格小于保存层 sanitize() 的上限
        assertTrue(AnalysisContext.MEMORY_PROMPT_MAX_FACTS < 100,
                "prompt limit must stay below MemoryConfigService maxKeyFacts upper bound (100)");
        assertTrue(AnalysisContext.MEMORY_PROMPT_MAX_SUMMARY_LENGTH < 2000,
                "prompt limit must stay below MemoryConfigService summaryMaxLength upper bound (2000)");
    }

    @Test
    void clampMemoryPromptLimit_treatsZeroOrNullAsUnset() {
        // 当前设计意图:0 或负数 = "未配置",兜底到安全上限。不是"配 0 = 关闭注入"。
        // 这条契约必须锁住,否则 formatMemoryForPrompt 里的 factLimit > 0 分支语义会漂移。
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS,
                AnalysisContext.clampMemoryPromptLimit(0, AnalysisContext.MEMORY_PROMPT_MAX_FACTS));
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS,
                AnalysisContext.clampMemoryPromptLimit(-5, AnalysisContext.MEMORY_PROMPT_MAX_FACTS));
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS,
                AnalysisContext.clampMemoryPromptLimit(null, AnalysisContext.MEMORY_PROMPT_MAX_FACTS));
    }

    @Test
    void clampMemoryPromptLimit_capsAtSafetyMax() {
        assertEquals(AnalysisContext.MEMORY_PROMPT_MAX_FACTS,
                AnalysisContext.clampMemoryPromptLimit(999, AnalysisContext.MEMORY_PROMPT_MAX_FACTS));
    }

    private static AnalysisContext contextWithFacts(int count) {
        List<String> facts = IntStream.rangeClosed(1, count)
                .mapToObj(i -> "fact-" + i)
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        return AnalysisContext.builder()
                .stockCode(STOCK_CODE)
                .recalledFacts(facts)
                .build();
    }

    private static AnalysisContext contextWithSummary(int length) {
        return AnalysisContext.builder()
                .stockCode(STOCK_CODE)
                .historySummary("s".repeat(length))
                .build();
    }

    private static String extractSummary(String prompt) {
        String marker = "### 历史观点摘录\n";
        int start = prompt.indexOf(marker);
        assertTrue(start >= 0, "summary section not found");
        start += marker.length();
        int end = prompt.indexOf("\n\n", start);
        assertTrue(end > start, "summary end not found");
        return prompt.substring(start, end);
    }

    private static String tail(String s) {
        return s.length() <= 10 ? s : s.substring(s.length() - 10);
    }
}
