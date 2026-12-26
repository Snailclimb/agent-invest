package com.agentinvest.vo.strategy;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class StrategyVO {
    private Long id;
    private String name;
    private String description;
    private String analysisMode;
    private Map<String, Object> defaultLlmConfig;
    private Map<String, Object> debateConfig;
    private List<Number> mcpServers;
    private Map<String, List<Number>> roleMcpServers;
    private String searchProvider;
    private Boolean isDefault;
    private Boolean isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
