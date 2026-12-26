package com.agentinvest.analysis.util;

import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationVO;
import lombok.experimental.UtilityClass;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 分析报告构建工具类
 * 负责将分析会话结果转换为 Markdown 格式的报告
 */
@UtilityClass
public class AnalysisReportBuilder {

    /**
     * 构建 Markdown 格式的分析报告
     *
     * @param session 分析会话实体
     * @return Markdown 格式的报告内容
     */
    public static String buildMarkdownReport(AnalysisSessionEntity session) {
        StringBuilder sb = new StringBuilder();
        sb.append("> 本报告仅供个人学习和研究，不构成投资建议。模型输出和第三方数据可能错误或延迟；项目不承诺第三方数据商业使用授权或服务可用性。请核实依据，自行判断风险，不将模型动作、目标价或止损价直接作为交易指令。\n\n");
        sb.append("> 以下内容为模型原文，未做全文事实核验。声明字段的核对结果请查看系统历史详情；价格复盘不等于交易收益证明。\n\n");
        sb.append("# AgentInvest 分析报告\n\n");
        sb.append("- 会话ID: ").append(session.getId()).append("\n");
        sb.append("- 股票代码: ").append(session.getStockCode()).append("\n");
        sb.append("- 股票名称: ").append(session.getStockName() == null ? "" : session.getStockName()).append("\n");
        sb.append("- 状态: ").append(session.getSessionStatus()).append("\n");
        sb.append("- 创建时间: ").append(session.getCreatedAt()).append("\n\n");
        sb.append("## 用户问题\n\n");
        sb.append(session.getUserQuery() == null ? "无" : session.getUserQuery()).append("\n\n");

        Map<String, Object> outputs = session.getOutputs();
        if (outputs == null || outputs.isEmpty()) {
            sb.append("## 分析输出\n\n无输出数据。\n");
            return sb.toString();
        }

        sb.append("## Core Thesis 汇总\n\n");
        Object coreThesesObj = outputs.get("coreTheses");
        if (coreThesesObj instanceof Map<?, ?> coreTheses) {
            for (Map.Entry<?, ?> entry : coreTheses.entrySet()) {
                sb.append("- ").append(entry.getKey()).append(": ").append(entry.getValue()).append("\n");
            }
        } else {
            sb.append("- 无\n");
        }

        sb.append("\n## Agent 全量输出\n\n");
        Object agentOutputsObj = outputs.get("agentOutputs");
        if (agentOutputsObj instanceof Map<?, ?> agentOutputs && !agentOutputs.isEmpty()) {
            List<Map.Entry<?, ?>> entries = new ArrayList<>(agentOutputs.entrySet());
            entries.sort(Comparator.comparing(e -> String.valueOf(e.getKey())));
            for (Map.Entry<?, ?> entry : entries) {
                sb.append("### ").append(entry.getKey()).append("\n\n");
                appendAgentText(sb, entry.getValue());
            }
        } else {
            sb.append("无输出数据。\n");
        }
        return sb.toString();
    }

    private static void appendAgentText(StringBuilder sb, Object output) {
        String fullOutput = null;
        String coreThesis = null;
        if (output instanceof AgentOutput agentOutput) {
            fullOutput = agentOutput.getFullOutput();
            coreThesis = agentOutput.getCoreThesis();
        } else if (output instanceof Map<?, ?> fields) {
            // JSONB 读取后的角色对象为 Map；只导出正文白名单，不序列化运行元数据。
            fullOutput = textValue(fields.get("fullOutput"));
            if (fullOutput == null) {
                fullOutput = textValue(fields.get("content"));
            }
            coreThesis = textValue(fields.get("coreThesis"));
        }
        if (fullOutput != null && !fullOutput.isBlank()) {
            sb.append(fullOutput).append("\n\n");
        } else if (coreThesis != null && !coreThesis.isBlank()) {
            sb.append("> 该角色未保存全文，以下仅为核心论点摘要。\n\n")
                    .append(coreThesis).append("\n\n");
        } else {
            sb.append("无可用模型原文。\n\n");
        }
    }

    private static String textValue(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    public static String buildReturnComparisonSection(AnalysisVerificationVO verification) {
        if (verification == null || verification.getReturnComparison() == null) return "";
        var comparison = verification.getReturnComparison();
        boolean comparable = "ALIGNED_WINDOW_V2".equals(comparison.getCalculationVersion())
                && "COMPARABLE".equals(comparison.getComparisonStatus());
        var sb = new StringBuilder("\n\n## 价格验证与收益口径\n\n");
        sb.append("- 标的参考价收益: ").append(percent(verification.getReturnPct())).append("\n");
        sb.append("- 严格超额收益: ").append(comparable ? percent(verification.getExcessReturnPct()) : "—").append("\n");
        sb.append("- 口径说明: ").append(comparison.getComparisonReason()).append("\n");
        if ("LEGACY_UNKNOWN".equals(comparison.getComparisonStatus())) {
            sb.append("- 旧版收益差值（仅保留原值）: ").append(percent(verification.getExcessReturnPct())).append("\n");
        }
        if (comparison.getStockWindowEndDate() != null) {
            sb.append("- 分析日: ").append(comparison.getAnalysisDate()).append("\n");
            sb.append("- 日 K 验证窗口: ").append(comparison.getStockWindowStartDate())
                    .append(" 至 ").append(comparison.getStockWindowEndDate()).append("\n");
            sb.append("- 参考报价时间: ").append(known(comparison.getReferencePriceTime())).append("\n");
            sb.append("- 参考报价来源: ").append(known(comparison.getReferencePriceSource())).append("\n");
            sb.append("- 基准区间: ").append(known(comparison.getBenchmarkStartDate()))
                    .append(" 至 ").append(known(comparison.getBenchmarkEndDate())).append("\n");
            sb.append("- 基准区间收益: ").append(percent(verification.getBenchmarkReturnPct())).append("\n");
            if (comparison.getBenchmarkUnavailableReason() != null) {
                sb.append("- 基准缺失原因: ").append(comparison.getBenchmarkUnavailableReason()).append("\n");
            }
            sb.append("\n标的收益仍以分析时冻结的参考价计算；日 K 窗口从分析日后的第一根开始。起点和复权口径未确认一致，价格复盘不等于交易收益。\n");
        }
        return sb.toString();
    }

    private static String percent(java.math.BigDecimal value) {
        return value == null ? "—" : value.toPlainString() + "%";
    }

    private static String known(String value) {
        return value == null ? "未记录" : value;
    }
}
