package com.agentinvest.agent.core.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 单次 Agent 工具调用的有界、脱敏证据快照。
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class ToolEvidenceSnapshot implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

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
