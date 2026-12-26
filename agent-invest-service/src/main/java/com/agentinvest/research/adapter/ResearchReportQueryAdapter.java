package com.agentinvest.research.adapter;

import com.agentinvest.agent.core.port.ResearchReportQueryPort;
import com.agentinvest.research.ResearchReportCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ResearchReportQueryAdapter implements ResearchReportQueryPort {

    private final ResearchReportCacheService researchReportCacheService;

    @Override
    public List<ResearchReportSummary> listRecentByStockCode(String stockCode, Integer limit) {
        return researchReportCacheService.listRecentByStockCode(stockCode, limit).stream()
                .map(entity -> new ResearchReportSummary(
                        entity.getStockCode(),
                        entity.getStockName(),
                        entity.getSource(),
                        entity.getTitle(),
                        entity.getSummary(),
                        entity.getUrl(),
                        entity.getPublishedAt()
                ))
                .toList();
    }
}
