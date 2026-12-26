package com.agentinvest.vo.analysis;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 分析任务发起响应
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class InitiateResponse {

    private String meetingId;

    private String ticket;

    private String analysisMode;

    private Integer debaterCount;

    /**
     * 辩手标签映射（辩论模式下有效），如 {"DEBATER_1": "DeepSeek", "DEBATER_2": "GLM"}
     */
    private Map<String, String> debaterLabels;
}
