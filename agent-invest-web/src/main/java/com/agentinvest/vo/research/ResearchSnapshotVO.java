package com.agentinvest.vo.research;

import com.agentinvest.research.workbench.model.ResearchSnapshotStatus;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 个股研究工作台快照响应。 */
public record ResearchSnapshotVO(
    String stockCode,
    ResearchSnapshotStatus status,
    OffsetDateTime generatedAt,
    Map<String, ResearchSectionVO> sections) {
    public ResearchSnapshotVO {
        sections = sections == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(sections));
    }
}
