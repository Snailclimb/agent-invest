package com.agentinvest.agent.util;

import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JsonUtilsIsolationTest {
    @Test
    void callerConfigurationDoesNotChangeSharedSerialization() throws Exception {
        var callerMapper = JsonUtils.getObjectMapper();
        callerMapper.enable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        LocalDate date = LocalDate.of(2026, 10, 6);

        assertThat(callerMapper.writeValueAsString(date)).isEqualTo("[2026,10,6]");
        assertThat(JsonUtils.toJson(date)).isEqualTo("\"2026-10-06\"");
        assertThat(JsonUtils.getObjectMapper().writeValueAsString(date)).isEqualTo("\"2026-10-06\"");
    }
}
