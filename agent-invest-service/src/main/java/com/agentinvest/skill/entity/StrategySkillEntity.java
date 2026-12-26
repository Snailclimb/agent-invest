package com.agentinvest.skill.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("strategy_skill")
public class StrategySkillEntity {

    private Long strategyId;

    private Long skillId;

    private Integer priority;
}
