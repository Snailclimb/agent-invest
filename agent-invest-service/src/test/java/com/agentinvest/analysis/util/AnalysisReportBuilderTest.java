package com.agentinvest.analysis.util;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalysisReportBuilderTest {

    @Test
    void exportsPersistedBodyAsMarkdownWithoutRuntimeMetadata() {
        String body = "#### 判断依据\n\n- 保留原始换行\n\n```json\n{\"price\": 100}\n```";
        String report = report(Map.of("fullOutput", body, "coreThesis", "摘要不替代全文",
                "inputTokens", 12345, "outputTokens", 6789, "usageMethod", "PROVIDER_USAGE"));

        assertTrue(report.contains("### RESEARCHER\n\n" + body + "\n\n"));
        assertTrue(report.contains("不构成投资建议"));
        assertTrue(report.contains("未做全文事实核验"));
        assertFalse(report.contains("inputTokens"));
        assertFalse(report.contains("outputTokens"));
        assertFalse(report.contains("PROVIDER_USAGE"));
        assertFalse(report.contains("摘要不替代全文"));
    }

    @Test
    void supportsInMemoryAgentOutputWithoutDumpingObject() {
        AgentOutput output = AgentOutput.success(AgentRole.RESEARCHER, "研究员全文", "研究摘要");
        output.setInputTokens(12345);
        String report = report(output);

        assertTrue(report.contains("### RESEARCHER\n\n研究员全文\n\n"));
        assertFalse(report.contains("AgentOutput("));
        assertFalse(report.contains("inputTokens"));
        assertFalse(report.contains("```json"));
    }

    @Test
    void supportsLegacyContentAndLabelsSummaryFallback() {
        assertTrue(report(Map.of("fullOutput", "  ", "content", "历史正文"))
                .contains("### RESEARCHER\n\n历史正文\n\n"));
        String report = report(Map.of("coreThesis", "只有摘要"));
        assertTrue(report.contains("该角色未保存全文，以下仅为核心论点摘要。\n\n只有摘要"));
    }

    @Test
    void missingOrMalformedBodyDoesNotDumpMetadataOrErrors() {
        for (Object output : new Object[]{Map.of("fullOutput", Map.of("secret", "runtime-detail"),
                "errorMessage", "internal-error", "inputTokens", 12345), "unexpected-object",
                AgentOutput.failure(AgentRole.RESEARCHER, "internal-error")}) {
            String report = report(output);
            assertTrue(report.contains("无可用模型原文。"));
            assertFalse(report.contains("runtime-detail"));
            assertFalse(report.contains("internal-error"));
            assertFalse(report.contains("unexpected-object"));
        }
    }

    @Test
    void emptyOutputMapsHaveExplicitEmptyState() {
        AnalysisSessionEntity session = new AnalysisSessionEntity();
        assertTrue(AnalysisReportBuilder.buildMarkdownReport(session).contains("无输出数据。"));
        session.setOutputs(Map.of("agentOutputs", Map.of()));
        assertTrue(AnalysisReportBuilder.buildMarkdownReport(session)
                .contains("## Agent 全量输出\n\n无输出数据。"));
    }

    @Test
    void returnComparisonExportDistinguishesUnknownLegacyAndUnavailableFromZero() {
        var verification = com.agentinvest.analysis.verification.vo.AnalysisVerificationVO.builder()
                .returnPct(new java.math.BigDecimal("20")).excessReturnPct(new java.math.BigDecimal("18"))
                .returnComparison(com.agentinvest.analysis.verification.vo.AnalysisReturnComparisonVO.fromDetail(null, "VERIFIED"))
                .build();
        String legacy = AnalysisReportBuilder.buildReturnComparisonSection(verification);
        assertTrue(legacy.contains("严格超额收益: —"));
        assertTrue(legacy.contains("旧版收益差值（仅保留原值）: 18%"));
        assertTrue(legacy.contains("旧记录"));
        verification.setExcessReturnPct(null);
        verification.setReturnComparison(com.agentinvest.analysis.verification.vo.AnalysisReturnComparisonVO.fromDetail(
                Map.of("calculationVersion", "ALIGNED_WINDOW_V2", "comparisonStatus", "NOT_COMPARABLE",
                        "comparisonReason", "基准数据不足", "stockWindowEndDate", "2026-01-09",
                        "benchmarkUnavailableReason", "MISSING_END_CLOSE"), "VERIFIED"));
        String missing = AnalysisReportBuilder.buildReturnComparisonSection(verification);
        assertTrue(missing.contains("基准区间收益: —"));
        assertTrue(missing.contains("MISSING_END_CLOSE"));
        assertFalse(missing.contains("严格超额收益: 0"));
    }

    private String report(Object output) {
        AnalysisSessionEntity session = new AnalysisSessionEntity();
        session.setOutputs(Map.of("agentOutputs", Map.of("RESEARCHER", output)));
        return AnalysisReportBuilder.buildMarkdownReport(session);
    }
}
