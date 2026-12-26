package com.agentinvest.agent.core.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Agent 角色枚举
 */
@Getter
@AllArgsConstructor
public enum AgentRole {

    RESEARCHER("RESEARCHER", "研究员", "负责收集和整理股票相关信息"),
    TECHNICAL_ANALYST("TECHNICAL_ANALYST", "技术分析师", "从K线形态和技术指标中发现投资机会"),
    SENTIMENT_ANALYST("SENTIMENT_ANALYST", "舆情分析师", "分析股吧舆情和市场情绪"),
    PORTFOLIO_MANAGER("PORTFOLIO_MANAGER", "投资经理", "综合各方意见做出最终投资决策"),

    // 辩论模式辩手角色
    DEBATER_1("DEBATER_1", "辩手 1", "辩论模式辩手 1"),
    DEBATER_2("DEBATER_2", "辩手 2", "辩论模式辩手 2"),
    DEBATER_3("DEBATER_3", "辩手 3", "辩论模式辩手 3");

    private final String code;
    private final String name;
    private final String description;

    public static AgentRole fromCode(String code) {
        for (AgentRole role : values()) {
            if (role.getCode().equals(code)) {
                return role;
            }
        }
        throw new IllegalArgumentException("Unknown agent role: " + code);
    }
}
