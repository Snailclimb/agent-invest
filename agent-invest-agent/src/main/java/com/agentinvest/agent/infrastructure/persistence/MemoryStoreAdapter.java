package com.agentinvest.agent.infrastructure.persistence;

import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.agent.infrastructure.persistence.MemoryService;
import com.agentinvest.agent.core.model.AnalysisContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class MemoryStoreAdapter implements MemoryStorePort {

    private final MemoryService memoryService;

    @Override
    public void enrichContext(AnalysisContext context) {
        memoryService.enrichContext(context);
    }

    @Override
    public void persistContext(AnalysisContext context) {
        memoryService.persistContext(context);
    }
}
