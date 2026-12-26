package com.agentinvest.analysis.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisEvidenceSnapshotVO {
    private String sessionId;
    private Integer totalCalls;
    private Integer succeededCalls;
    private Integer failedCalls;
    private Integer incompleteCalls;
    private Boolean replayReady;
    private List<EvidenceItemVO> items;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class EvidenceItemVO {
        private String toolCallId;
        private String roleCode;
        private String toolName;
        private String input;
        private String output;
        private String status;
        private String inputHash;
        private String outputHash;
        private Boolean inputTruncated;
        private Boolean outputTruncated;
        private LocalDateTime startedAt;
        private LocalDateTime completedAt;
        private Long durationMs;
    }
}
