package com.agentinvest.form.memory;

import lombok.Data;

/**
 * 记忆配置保存表单。
 */
@Data
public class MemoryConfigForm {

    private Boolean enabled;
    private String summaryModel;
    private Integer recentRoundsKeep;
    private Integer compressionThreshold;
    private Integer maxKeyFacts;
    private Integer summaryMaxLength;
}
