package com.agentinvest.controller;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.analysis.AnalysisReportService;
import com.agentinvest.analysis.AnalysisAdmissionService;
import com.agentinvest.analysis.AnalysisSessionDomainService;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.skill.SkillDomainService;
import com.agentinvest.strategy.StrategyDomainService;
import com.agentinvest.watchlist.WatchlistDomainService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnalysisControllerSummaryTest {

    @Test
    void getHistorySummary_capsLimitAndUsesProjectionQuery() {
        AnalysisSessionDomainService sessionService = mock(AnalysisSessionDomainService.class);
        when(sessionService.queryRecentSummaries(42L, 10)).thenReturn(List.of());
        AnalysisController controller = new AnalysisController(mock(AgentOrchestrator.class),
                sessionService,
                mock(com.agentinvest.analysis.AnalysisExecutionService.class),
                mock(AnalysisReportService.class),
                mock(com.agentinvest.analysis.AnalysisEvidenceQueryService.class),
                mock(SkillDomainService.class),
                new com.agentinvest.analysis.AnalysisInitiationService(mock(AgentOrchestrator.class), sessionService, mock(StrategyDomainService.class), mock(MarketDataService.class), mock(WatchlistDomainService.class), mock(AnalysisAdmissionService.class), new com.agentinvest.analysis.AnalysisTicketService(mock(RedisTemplate.class))),
                new com.agentinvest.analysis.AnalysisTicketService(mock(RedisTemplate.class)),
                mock(com.agentinvest.analysis.AnalysisResumeService.class));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);

            controller.getHistorySummary(100);
        }

        verify(sessionService).queryRecentSummaries(42L, 10);
    }
}
