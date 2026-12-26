package com.agentinvest.research.workbench.model;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 个股研究工作台快照。 */
public record ResearchSnapshot(
    String stockCode,
    ResearchSnapshotStatus status,
    OffsetDateTime generatedAt,
    Map<String, ResearchSection> sections) {
    public ResearchSnapshot {
        sections = sections == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(sections));
    }
}
