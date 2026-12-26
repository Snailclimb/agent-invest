package com.agentinvest.agent.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownOutputNormalizerTest {

    @Test
    void insertsBlankLinesBeforeGluedHeadings() {
        String in = "摘要。## 标题\n\n正文";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("。\n\n## 标题"));
    }

    @Test
    void insertsBlankLineBeforeChineseBracketSection() {
        String in = "一段。【趋势判断】震荡";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertEquals("一段。\n\n【趋势判断】震荡", out);
    }

    @Test
    void insertsSpaceAfterHashesAtLineStart() {
        String in = "####工具调用结果摘要\n\n- item";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.startsWith("#### 工具调用结果摘要"));
    }

    @Test
    void convertsCoreThesisTags() {
        String in = "前文<core_thesis>论点</core_thesis>";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("### 核心论点"));
        assertFalse(out.contains("core_thesis"));
    }

    @Test
    void splitsSummaryBulletGluedToHeading() {
        String in = "报告###工具调用结果摘要- 实时行情：最新价";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("### 工具调用结果摘要"));
        assertTrue(out.contains("\n\n- 实时行情："));
    }

    // ==================== 新增规则的回归测试 ====================

    @Test
    void normalizesOrderedListWithHalfWidthParens() {
        String in = "## 主要风险\n\n1) 自适应波动失控\n2) 短期布林上轨压力\n3) 宏观流动性收窄";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("1. 自适应波动失控"), "1) 应转为 1.");
        assertTrue(out.contains("2. 短期布林上轨压力"));
        assertTrue(out.contains("3. 宏观流动性收窄"));
    }

    @Test
    void normalizesOrderedListWithFullWidthParens() {
        String in = "## 主要风险\n\n1）自适应波动失控\n2）短期布林上轨压力";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("1. 自适应波动失控"), "1）应转为 1.");
        assertTrue(out.contains("2. 短期布林上轨压力"));
    }

    @Test
    void doesNotTouchInlineParens() {
        String in = "正文中提到第 1) 条规则后继续。";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertEquals(in, out, "正文里非行首的 1) 不应被改写");
    }

    @Test
    void normalizesMiddleDotBullet() {
        String in = "## 核心聚焦\n\n· 议题一\n· 议题二";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("- 议题一"));
        assertTrue(out.contains("- 议题二"));
        assertFalse(out.contains("· 议题"));
    }

    @Test
    void normalizesStarBulletButPreservesBold() {
        String in = "## 要点\n\n* 关键A\n* 关键B\n\n这里有 **bold** 不能动。";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("- 关键A"));
        assertTrue(out.contains("- 关键B"));
        assertTrue(out.contains("**bold**"), "**bold** 必须保留");
    }

    @Test
    void removesStandaloneBulletMarker() {
        String in = "数据采集完成。\n-\n## 基础研究分析";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertFalse(out.contains("\n-\n"), "单独一行 - 不应渲染为空列表项");
        assertTrue(out.contains("数据采集完成。\n\n## 基础研究分析"));
    }

    @Test
    void mergesDanglingOrderedMarkerWithFollowingText() {
        String in = "1.\n【触发原因】5分钟涨跌、成交量";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertEquals("1. 【触发原因】5分钟涨跌、成交量", out);
    }

    @Test
    void keepsChineseBracketTextInsideListItem() {
        String in = "1. 【触发原因】5分钟涨跌、成交量";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertEquals(in, out);
    }

    @Test
    void dropsDanglingOrderedMarkerBeforeBlockStart() {
        String in = "1.\n## 技术分析报告";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertFalse(out.contains("1. ##"), "编号不能和标题硬拼成列表项");
        assertEquals("## 技术分析报告", out.trim());
    }

    @Test
    void rewritesMalformedTableLinesToList() {
        String in = "## 数据获取结果摘要\n\n|最新价1458.49元，涨跌幅+2.78%\n|PE 16.76倍\n|换手率2%";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("- 最新价1458.49元，涨跌幅+2.78%"));
        assertTrue(out.contains("- PE 16.76倍"));
        assertTrue(out.contains("- 换手率2%"));
    }

    @Test
    void rewritesPipeWrappedListItems() {
        String in = "- | 99.46 元（-0.52%） |\n| K线区间\n- | 2026-03-27 ~ 2026-04-24 |";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("- 99.46 元（-0.52%）"));
        assertTrue(out.contains("- K线区间"));
        assertTrue(out.contains("- 2026-03-27 ~ 2026-04-24"));
        assertFalse(out.contains("| 99.46"));
    }

    @Test
    void rewritesPipeWrappedRowsWithMultipleCells() {
        String in = "- | 指标 | 数值 |\n| 最新价 | 99.46 元 |";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("- 指标 数值"));
        assertTrue(out.contains("- 最新价 99.46 元"));
    }

    @Test
    void preservesValidMarkdownTable() {
        String in = "## 数据\n\n| 指标 | 数值 |\n| --- | --- |\n| 最新价 | 1458.49 元 |\n| PE | 16.76 倍 |";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("| 指标 | 数值 |"), "完整表格的表头不能被改");
        assertTrue(out.contains("| --- | --- |"), "表头分隔行必须保留");
        assertTrue(out.contains("| 最新价 | 1458.49 元 |"), "数据行不能被改成列表");
        assertFalse(out.contains("- 最新价 | 1458.49 元 |"));
    }

    @Test
    void doesNotTouchSinglePipeLineToAvoidFalsePositive() {
        String in = "正文。\n|单独一行带管道符\n更多正文。";
        String out = MarkdownOutputNormalizer.normalize(in);
        assertTrue(out.contains("|单独一行带管道符"), "单独一行的 | 不应被改写，避免误伤");
    }
}
