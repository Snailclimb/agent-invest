package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.application.AgentFactory;
import com.agentinvest.agent.infrastructure.agentscope.react.PortfolioManagerReActAgent;
import com.agentinvest.agent.infrastructure.agentscope.react.ResearcherReActAgent;
import com.agentinvest.agent.infrastructure.agentscope.react.SentimentAnalystReActAgent;
import com.agentinvest.agent.infrastructure.agentscope.react.TechnicalAnalystReActAgent;
import com.agentinvest.agent.core.model.AgentRole;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;

/**
 * AgentScope 集成配置
 *
 * 将所有 ReActAgent 注册到 AgentFactory，
 * 作为各角色标识符的默认实现。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class AgentScopeIntegrationConfig {

    private final AgentFactory agentFactory;

    private final ResearcherReActAgent researcherReActAgent;
    private final TechnicalAnalystReActAgent technicalAnalystReActAgent;
    private final SentimentAnalystReActAgent sentimentAnalystReActAgent;
    private final PortfolioManagerReActAgent portfolioManagerReActAgent;

    @PostConstruct
    public void initAgentScopeIntegration() {
        agentFactory.registerAgent(AgentRole.RESEARCHER,          () -> researcherReActAgent);
        agentFactory.registerAgent(AgentRole.TECHNICAL_ANALYST,   () -> technicalAnalystReActAgent);
        agentFactory.registerAgent(AgentRole.SENTIMENT_ANALYST,   () -> sentimentAnalystReActAgent);
        agentFactory.registerAgent(AgentRole.PORTFOLIO_MANAGER,   () -> portfolioManagerReActAgent);

        log.info("agentscope_react_agents_registered roles={}", agentFactory.getRegisteredRoles());
    }
}
