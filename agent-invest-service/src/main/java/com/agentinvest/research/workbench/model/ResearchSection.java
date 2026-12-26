package com.agentinvest.research.workbench.model;

import java.util.List;

/** 工作台分区聚合结果。 */
public record ResearchSection(
    ResearchSectionStatus status,
    Object data,
    List<ResearchSourceResult> sources) {
    public ResearchSection {
        sources = sources == null ? null : List.copyOf(sources);
    }
}
