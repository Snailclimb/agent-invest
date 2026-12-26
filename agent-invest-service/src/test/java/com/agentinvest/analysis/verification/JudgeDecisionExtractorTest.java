package com.agentinvest.analysis.verification;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class JudgeDecisionExtractorTest {

    @Test
    void extract_parsesTaggedJudgeJson() {
        JudgeDecisionExtractor extractor = new JudgeDecisionExtractor();
        Map<String, Object> result = extractor.extract("""
                结论摘要
                <judge_json>
                {
                  "adoptedDebaters": ["DEBATER_1"],
                  "rejectedDebaters": ["DEBATER_2"],
                  "coreDisagreements": ["估值是否透支"],
                  "finalWeights": {"DEBATER_1": 0.7, "DEBATER_2": 0.3},
                  "rationale": "采纳更贴近数据的一侧"
                }
                </judge_json>
                """);

        assertNotNull(result);
        assertEquals(List.of("DEBATER_1"), result.get("adoptedDebaters"));
        assertEquals(List.of("DEBATER_2"), result.get("rejectedDebaters"));
        assertEquals("采纳更贴近数据的一侧", result.get("rationale"));
        assertEquals(0.7, ((Map<?, ?>) result.get("finalWeights")).get("DEBATER_1"));
    }
}
