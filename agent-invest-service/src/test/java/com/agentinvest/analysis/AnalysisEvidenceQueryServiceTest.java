package com.agentinvest.analysis;

import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.analysis.vo.AnalysisEvidenceSnapshotVO;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnalysisEvidenceQueryServiceTest {

    @Test
    void returnsOwnedSessionEvidenceAndDerivesReplayReadiness() {
        AnalysisSessionMapper mapper = mock(AnalysisSessionMapper.class);
        AnalysisEvidenceQueryService service = new AnalysisEvidenceQueryService(mapper);
        Map<String, Object> successful = evidence("SUCCESS", false);
        Map<String, Object> truncated = evidence("SUCCESS", true);
        when(mapper.selectEvidenceSession(anyString(), anyLong())).thenReturn(AnalysisSessionEntity.builder()
                .id("session-1")
                .userId(7L)
                .toolEvidence(List.of(successful, truncated))
                .build());

        AnalysisEvidenceSnapshotVO snapshot = service.getEvidence("session-1", 7L);

        assertEquals(2, snapshot.getTotalCalls());
        assertEquals(2, snapshot.getSucceededCalls());
        assertEquals(0, snapshot.getFailedCalls());
        assertFalse(snapshot.getReplayReady());
        assertEquals("get_kline", snapshot.getItems().getFirst().getToolName());
    }

    @Test
    void hidesWhetherAnUnownedSessionExists() {
        AnalysisSessionMapper mapper = mock(AnalysisSessionMapper.class);
        AnalysisEvidenceQueryService service = new AnalysisEvidenceQueryService(mapper);
        when(mapper.selectEvidenceSession(anyString(), anyLong())).thenReturn(null);

        BusinessException error = assertThrows(
                BusinessException.class,
                () -> service.getEvidence("other-user-session", 7L));

        assertEquals(ResultCode.ANALYSIS_NOT_FOUND.getCode(), error.getCode());
    }

    private Map<String, Object> evidence(String status, boolean truncated) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("toolCallId", "call-1");
        item.put("roleCode", "RESEARCHER");
        item.put("toolName", "get_kline");
        item.put("input", "{\"stockCode\":\"sh600519\"}");
        item.put("output", "[]");
        item.put("status", status);
        item.put("inputHash", "a".repeat(64));
        item.put("outputHash", "b".repeat(64));
        item.put("inputTruncated", false);
        item.put("outputTruncated", truncated);
        item.put("durationMs", 12L);
        item.put("startedAt", "2026-07-21T10:00:00");
        item.put("completedAt", "2026-07-21T10:00:00.012");
        return item;
    }
}
