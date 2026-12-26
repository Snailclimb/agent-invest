package com.agentinvest.monitor;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import java.util.Arrays;
import java.util.Optional;

public enum ScheduledNotificationTask {
    WATCHLIST_RISK_SCAN(
            "WATCHLIST_RISK_SCAN",
            "开盘前风险扫描",
            "交易日前检查自选股的回撤、均线和波动风险。",
            "RISK_SCAN",
            "自选股开盘前风险扫描",
            "交易日 09:05"),
    WATCHLIST_DAILY_REPORT(
            "WATCHLIST_DAILY_REPORT",
            "自选股收盘日报",
            "交易日收盘后汇总自选股涨跌、行情和最近分析观点。",
            "REPORT",
            "自选股收盘日报",
            "交易日 15:10");

    public static final String WATCHLIST_STOCK_CODE = "WATCHLIST";
    public static final String WATCHLIST_STOCK_NAME = "自选股";

    private final String taskId;
    private final String taskName;
    private final String description;
    private final String eventStatus;
    private final String eventTitle;
    private final String defaultScheduleText;

    ScheduledNotificationTask(
            String taskId,
            String taskName,
            String description,
            String eventStatus,
            String eventTitle,
            String defaultScheduleText) {
        this.taskId = taskId;
        this.taskName = taskName;
        this.description = description;
        this.eventStatus = eventStatus;
        this.eventTitle = eventTitle;
        this.defaultScheduleText = defaultScheduleText;
    }

    public String taskId() {
        return taskId;
    }

    public String taskName() {
        return taskName;
    }

    public String description() {
        return description;
    }

    public String ruleType() {
        return taskId;
    }

    public String eventStatus() {
        return eventStatus;
    }

    public String eventTitle() {
        return eventTitle;
    }

    public String defaultScheduleText() {
        return defaultScheduleText;
    }

    public static Optional<ScheduledNotificationTask> fromTaskId(String taskId) {
        String normalized = normalize(taskId);
        return Arrays.stream(values())
                .filter(task -> task.taskId.equals(normalized))
                .findFirst();
    }

    public static ScheduledNotificationTask require(String taskId) {
        return fromTaskId(taskId)
                .orElseThrow(() -> new BusinessException(
                        ResultCode.BAD_REQUEST,
                        "不支持的定时通知任务: " + taskId));
    }

    private static String normalize(String taskId) {
        return taskId == null ? "" : taskId.trim().toUpperCase();
    }
}
