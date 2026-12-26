package com.agentinvest.analysis;

/** 尚未进入编排的容量失败；原因码稳定保存到会话 outputs。 */
public class AnalysisCapacityException extends RuntimeException {

    public enum Reason {
        ANALYSIS_CAPACITY_FULL("分析任务已满，请稍后重新发起分析"),
        ANALYSIS_QUEUE_TIMEOUT("分析排队超时，请稍后重新发起分析"),
        ANALYSIS_EXECUTOR_STOPPED("分析服务正在停止，请稍后重新发起分析");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;

    public AnalysisCapacityException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
