package com.agentinvest.analysis.vo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalysisSessionVOBuilderTest {

    @Test
    @DisplayName("builder creates object with all fields set")
    void builder_allFieldsSet() {
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> outputs = Map.of("score", 85, "verdict", "bullish");

        AnalysisSessionVO vo = AnalysisSessionVO.builder()
                .id("session-001")
                .userId(42L)
                .stockCode("600519")
                .stockName("贵州茅台")
                .strategyId(1L)
                .userQuery("分析茅台走势")
                .sessionStatus("COMPLETED")
                .analysisMode("DEBATE")
                .outputs(outputs)
                .startedAt(now.minusMinutes(10))
                .completedAt(now)
                .createdAt(now.minusMinutes(10))
                .build();

        assertEquals("session-001", vo.getId());
        assertEquals(42L, vo.getUserId());
        assertEquals("600519", vo.getStockCode());
        assertEquals("贵州茅台", vo.getStockName());
        assertEquals(1L, vo.getStrategyId());
        assertEquals("分析茅台走势", vo.getUserQuery());
        assertEquals("COMPLETED", vo.getSessionStatus());
        assertEquals("DEBATE", vo.getAnalysisMode());
        assertEquals(outputs, vo.getOutputs());
        assertEquals(now.minusMinutes(10), vo.getStartedAt());
        assertEquals(now, vo.getCompletedAt());
        assertEquals(now.minusMinutes(10), vo.getCreatedAt());
    }

    @Test
    @DisplayName("builder creates object with default null fields")
    void builder_defaultFieldsAreNull() {
        AnalysisSessionVO vo = AnalysisSessionVO.builder().build();

        assertNotNull(vo);
        assertNull(vo.getId());
        assertNull(vo.getUserId());
        assertNull(vo.getStockCode());
        assertNull(vo.getStockName());
        assertNull(vo.getStrategyId());
        assertNull(vo.getUserQuery());
        assertNull(vo.getSessionStatus());
        assertNull(vo.getAnalysisMode());
        assertNull(vo.getOutputs());
        assertNull(vo.getStartedAt());
        assertNull(vo.getCompletedAt());
        assertNull(vo.getCreatedAt());
    }

    @Test
    @DisplayName("builder partial fields then setter")
    void builder_partialFields_restCanUseSetters() {
        AnalysisSessionVO vo = AnalysisSessionVO.builder()
                .id("session-002")
                .stockCode("000001")
                .build();

        assertEquals("session-002", vo.getId());
        assertEquals("000001", vo.getStockCode());
        assertNull(vo.getUserId());

        // Lombok @Data generates setters
        vo.setUserId(99L);
        assertEquals(99L, vo.getUserId());
    }

    @Test
    @DisplayName("no-args constructor creates empty object")
    void noArgsConstructor_createsEmptyObject() {
        AnalysisSessionVO vo = new AnalysisSessionVO();
        assertNotNull(vo);
        assertNull(vo.getId());
        assertNull(vo.getUserId());
    }

    @Test
    @DisplayName("all-args constructor sets all fields")
    void allArgsConstructor_setsAllFields() {
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> outputs = Map.of("key", "value");

        AnalysisSessionVO vo = new AnalysisSessionVO(
                "session-003", 7L, "300750",
                "宁德时代", 2L, "分析走势",
                "RUNNING", "REACT", outputs,
                null, now, null, now, null
        );

        assertEquals("session-003", vo.getId());
        assertEquals(7L, vo.getUserId());
        assertEquals("300750", vo.getStockCode());
        assertEquals("宁德时代", vo.getStockName());
        assertEquals(2L, vo.getStrategyId());
        assertEquals("分析走势", vo.getUserQuery());
        assertEquals("RUNNING", vo.getSessionStatus());
        assertEquals("REACT", vo.getAnalysisMode());
        assertEquals(1, vo.getOutputs().size());
        assertEquals(now, vo.getStartedAt());
        assertNull(vo.getCompletedAt());
        assertEquals(now, vo.getCreatedAt());
    }

    @Test
    @DisplayName("equals and hashCode work correctly")
    void equalsAndHashCode_sameValues_areEqual() {
        AnalysisSessionVO vo1 = AnalysisSessionVO.builder().id("abc").userId(1L).build();
        AnalysisSessionVO vo2 = AnalysisSessionVO.builder().id("abc").userId(1L).build();

        assertEquals(vo1, vo2);
        assertEquals(vo1.hashCode(), vo2.hashCode());
    }

    @Test
    @DisplayName("toString contains field values")
    void toString_containsFields() {
        AnalysisSessionVO vo = AnalysisSessionVO.builder()
                .id("session-004")
                .stockCode("600519")
                .build();

        String str = vo.toString();
        assertTrue(str.contains("session-004"));
        assertTrue(str.contains("600519"));
    }
}
