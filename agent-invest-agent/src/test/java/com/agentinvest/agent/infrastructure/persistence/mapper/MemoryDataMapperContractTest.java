package com.agentinvest.agent.infrastructure.persistence.mapper;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryDataMapperContractTest {

    @Test
    void recentRoundRetentionUsesCompleteSessionsAsTheConfiguredUnit() throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/mapper/MemoryDataMapper.xml")) {
            assertNotNull(input);
            String mapperXml = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("\\s+", " ");

            assertTrue(mapperXml.contains("GROUP BY session_id"));
            assertTrue(mapperXml.contains("ORDER BY MAX(created_at) DESC"));
            assertTrue(mapperXml.contains("COUNT(DISTINCT session_id)"));
        }
    }
}
