package com.agentinvest.vo.research;

import com.agentinvest.research.workbench.model.ResearchSectionStatus;

import java.util.List;

/** 工作台分区响应。 */
public record ResearchSectionVO(
    ResearchSectionStatus status,
    Object data,
    List<ResearchSourceVO> sources) {
    public ResearchSectionVO {
        sources = sources == null ? null : List.copyOf(sources);
    }
}
