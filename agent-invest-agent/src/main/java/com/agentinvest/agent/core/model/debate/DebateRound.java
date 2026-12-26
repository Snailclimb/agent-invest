package com.agentinvest.agent.core.model.debate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 单轮辩论记录（内存模型）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DebateRound {
    /**
     * 轮次编号：0 = 独立立论, 1+ = 交叉质疑
     */
    private int roundNumber;

    /**
     * 该轮各辩手的结果
     */
    private List<DebaterResult> results;
}
