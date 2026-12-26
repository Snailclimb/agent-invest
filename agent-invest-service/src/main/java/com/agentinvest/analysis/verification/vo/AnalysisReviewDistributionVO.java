package com.agentinvest.analysis.verification.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisReviewDistributionVO {

    private Map<String, Integer> stance;
    private Map<String, Integer> status;
    private Map<String, Integer> hit;
}
