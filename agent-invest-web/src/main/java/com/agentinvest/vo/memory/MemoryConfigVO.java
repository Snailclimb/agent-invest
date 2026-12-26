package com.agentinvest.vo.memory;

import lombok.Builder;
import lombok.Data;

/**
 * 记忆配置响应。
 */
@Data
@Builder
public class MemoryConfigVO {

    private Boolean enabled;
    private String summaryModel;
    private Integer recentRoundsKeep;
    private Integer compressionThreshold;
    private Integer maxKeyFacts;
    private Integer summaryMaxLength;
}
