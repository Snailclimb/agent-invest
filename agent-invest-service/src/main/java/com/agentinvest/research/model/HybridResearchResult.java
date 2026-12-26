package com.agentinvest.research.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HybridResearchResult {

    private List<ResearchItem> items;

    private String snapshotJson;

    private String freshnessSummary;

    private String freshnessLevel;

    private Boolean strongRecommendationAllowed;

    private String penaltyReason;

    private String financialData;
}
