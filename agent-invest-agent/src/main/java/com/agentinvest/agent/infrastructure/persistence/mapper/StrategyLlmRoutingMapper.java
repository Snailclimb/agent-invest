package com.agentinvest.agent.infrastructure.persistence.mapper;

import org.apache.ibatis.annotations.Param;

public interface StrategyLlmRoutingMapper {

    String selectAgentConfigJson(@Param("strategyId") Long strategyId, @Param("agentRole") String agentRole);

    String selectStrategyDefaultJson(@Param("strategyId") Long strategyId);
}
