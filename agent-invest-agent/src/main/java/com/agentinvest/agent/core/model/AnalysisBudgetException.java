package com.agentinvest.agent.core.model;

public class AnalysisBudgetException extends RuntimeException {
    public enum Reason {
        ANALYSIS_DEADLINE_EXCEEDED("分析已达到总执行时限，已保留现有输出"),
        ANALYSIS_MODEL_BUDGET_EXHAUSTED("分析模型调用预算已耗尽，已保留现有输出"),
        ANALYSIS_TOOL_BUDGET_EXHAUSTED("分析工具调用预算已耗尽，已保留现有输出"),
        ANALYSIS_EXECUTION_FINISHED("分析执行已结束，不再接受新的调用");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;

    public AnalysisBudgetException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
