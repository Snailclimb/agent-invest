package com.agentinvest.strategy;

import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.strategy.entity.Strategy;

import java.util.List;

/**
 * 策略领域服务接口
 */
public interface StrategyDomainService {

    List<Strategy> getUserStrategies();

    Strategy getDefaultStrategy();

    Strategy getUserStrategyById(Long id);

    Strategy createStrategy(Strategy strategy);

    Strategy updateStrategy(Long id, Strategy strategy);

    void deleteStrategy(Long id);

    DebateConfig resolveDebateConfig(Strategy strategy);

    Strategy getById(Long id);
}
