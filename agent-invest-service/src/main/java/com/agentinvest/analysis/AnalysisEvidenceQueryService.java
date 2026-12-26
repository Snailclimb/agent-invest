package com.agentinvest.analysis;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.ToolEvidenceSnapshot;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.analysis.vo.AnalysisEvidenceSnapshotVO;
import com.agentinvest.analysis.vo.AnalysisEvidenceSnapshotVO.EvidenceItemVO;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.SensitiveTextSanitizer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AnalysisEvidenceQueryService {

    private final AnalysisSessionMapper sessionMapper;

    public AnalysisEvidenceSnapshotVO getEvidence(String sessionId, Long userId) {
        AnalysisSessionEntity session = sessionMapper.selectEvidenceSession(sessionId, userId);
        if (session == null) {
            throw new BusinessException(ResultCode.ANALYSIS_NOT_FOUND, "会话不存在或无权限访问");
        }

        List<EvidenceItemVO> items = extractEvidence(session.getToolEvidence());
        int succeeded = (int) items.stream().filter(item -> "SUCCESS".equals(item.getStatus())).count();
        int failed = (int) items.stream().filter(item -> "FAILED".equals(item.getStatus())).count();
        int incomplete = items.size() - succeeded - failed;
        boolean replayReady = !items.isEmpty() && items.stream().allMatch(item ->
                "SUCCESS".equals(item.getStatus())
                        && !Boolean.TRUE.equals(item.getInputTruncated())
                        && !Boolean.TRUE.equals(item.getOutputTruncated()));

        return AnalysisEvidenceSnapshotVO.builder()
                .sessionId(session.getId())
                .totalCalls(items.size())
                .succeededCalls(succeeded)
                .failedCalls(failed)
                .incompleteCalls(incomplete)
                .replayReady(replayReady)
                .items(items)
                .build();
    }

    private List<EvidenceItemVO> extractEvidence(List<?> rawItems) {
        if (rawItems == null || rawItems.isEmpty()) {
            return List.of();
        }
        List<EvidenceItemVO> items = new ArrayList<>();
        for (Object raw : rawItems) {
            if (items.size() >= AnalysisContext.MAX_TOOL_EVIDENCE_ITEMS) {
                break;
            }
            EvidenceItemVO item = toItem(raw);
            if (item != null) {
                items.add(item);
            }
        }
        return List.copyOf(items);
    }

    private EvidenceItemVO toItem(Object raw) {
        if (raw instanceof ToolEvidenceSnapshot snapshot) {
            return sanitizeItem(
                    snapshot.getToolCallId(), snapshot.getRoleCode(), snapshot.getToolName(),
                    snapshot.getInput(), snapshot.getOutput(), snapshot.getStatus(),
                    snapshot.getInputHash(), snapshot.getOutputHash(),
                    snapshot.getInputTruncated(), snapshot.getOutputTruncated(),
                    snapshot.getStartedAt(), snapshot.getCompletedAt(), snapshot.getDurationMs());
        }
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        return sanitizeItem(
                stringValue(map.get("toolCallId")),
                stringValue(map.get("roleCode")),
                stringValue(map.get("toolName")),
                stringValue(map.get("input")),
                stringValue(map.get("output")),
                stringValue(map.get("status")),
                stringValue(map.get("inputHash")),
                stringValue(map.get("outputHash")),
                booleanValue(map.get("inputTruncated")),
                booleanValue(map.get("outputTruncated")),
                dateTimeValue(map.get("startedAt")),
                dateTimeValue(map.get("completedAt")),
                longValue(map.get("durationMs")));
    }

    private EvidenceItemVO sanitizeItem(
            String toolCallId,
            String roleCode,
            String toolName,
            String input,
            String output,
            String status,
            String inputHash,
            String outputHash,
            Boolean inputTruncated,
            Boolean outputTruncated,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            Long durationMs) {
        SensitiveTextSanitizer.SanitizedText safeInput = SensitiveTextSanitizer.sanitize(
                input, AnalysisContext.TOOL_EVIDENCE_INPUT_MAX_LENGTH);
        SensitiveTextSanitizer.SanitizedText safeOutput = SensitiveTextSanitizer.sanitize(
                output, AnalysisContext.TOOL_EVIDENCE_OUTPUT_MAX_LENGTH);
        return EvidenceItemVO.builder()
                .toolCallId(toolCallId)
                .roleCode(roleCode)
                .toolName(toolName)
                .input(safeInput.text())
                .output(safeOutput.text())
                .status(status)
                .inputHash(validHash(inputHash) ? inputHash : safeInput.sha256())
                .outputHash(validHash(outputHash) ? outputHash : safeOutput.sha256())
                .inputTruncated(Boolean.TRUE.equals(inputTruncated) || safeInput.truncated())
                .outputTruncated(Boolean.TRUE.equals(outputTruncated) || safeOutput.truncated())
                .startedAt(startedAt)
                .completedAt(completedAt)
                .durationMs(durationMs)
                .build();
    }

    private boolean validHash(String value) {
        return value != null && value.matches("[a-fA-F0-9]{64}");
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Boolean booleanValue(Object value) {
        return value == null ? Boolean.FALSE : Boolean.valueOf(String.valueOf(value));
    }

    private Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? null : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private LocalDateTime dateTimeValue(Object value) {
        if (value instanceof LocalDateTime localDateTime) {
            return localDateTime;
        }
        try {
            return value == null ? null : LocalDateTime.parse(String.valueOf(value));
        } catch (DateTimeParseException ex) {
            return null;
        }
    }
}
