package com.agentinvest.controller;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.analysis.AnalysisEvidenceQueryService;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

class AnalysisControllerHistoryDateTest {

    @Test
    void getHistory_convertsIsoDatesToInclusiveDayRange() {
        AnalysisSessionDomainService sessionService = mock(AnalysisSessionDomainService.class);
        AnalysisController controller = new AnalysisController(mock(AgentOrchestrator.class),
                sessionService,
                mock(com.agentinvest.analysis.AnalysisExecutionService.class),
                mock(AnalysisReportService.class),
                mock(AnalysisEvidenceQueryService.class),
                mock(SkillDomainService.class),
                new com.agentinvest.analysis.AnalysisInitiationService(mock(AgentOrchestrator.class), sessionService, mock(StrategyDomainService.class), mock(MarketDataService.class), mock(WatchlistDomainService.class), mock(AnalysisAdmissionService.class), new com.agentinvest.analysis.AnalysisTicketService(mock(RedisTemplate.class))),
                new com.agentinvest.analysis.AnalysisTicketService(mock(RedisTemplate.class)),
                mock(com.agentinvest.analysis.AnalysisResumeService.class));
        LocalDate startDate = LocalDate.of(2026, 7, 1);
        LocalDate endDate = LocalDate.of(2026, 7, 31);

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);

            controller.getHistory(1, 20, null, null, startDate, endDate);
        }

        verify(sessionService).queryHistory(
                42L,
                1,
                20,
                null,
                null,
                LocalDateTime.of(startDate, LocalTime.MIN),
                LocalDateTime.of(endDate, LocalTime.MAX));
    }
}
