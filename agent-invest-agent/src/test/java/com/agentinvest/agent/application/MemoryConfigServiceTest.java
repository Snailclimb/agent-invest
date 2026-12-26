package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.MemoryConfig;
import com.agentinvest.agent.core.port.MemoryConfigPort;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁住保存层 MemoryConfigService.sanitize() 的钳制范围契约。
 *
 * 不依赖 Mockito:MemoryConfigPort 是 2 方法接口,用匿名类手写 stub 更稳定,
 * 避免依赖 Mockito inline mock maker 的 agent 挂载行为。
 */
class MemoryConfigServiceTest {

    private static final Long USER_ID = 7L;

    @Test
    void getConfig_returnsDefaultWhenUserMissing() {
        MemoryConfigPort port = stubPort(null, null);

        MemoryConfig config = new MemoryConfigService(port).getConfig(USER_ID);

        assertTrue(config.getEnabled());
        assertEquals(4, config.getRecentRoundsKeep());
        assertEquals(5, config.getCompressionThreshold());
        assertEquals(20, config.getMaxKeyFacts());
        assertEquals(300, config.getSummaryMaxLength());
    }

    @Test
    void getConfig_returnsDefaultWhenUserIdNull() {
        MemoryConfigPort port = stubPort(null, null);

        MemoryConfig config = new MemoryConfigService(port).getConfig(null);

        assertTrue(config.getEnabled());
        assertEquals(20, config.getMaxKeyFacts());
        assertEquals(300, config.getSummaryMaxLength());
    }

    @Test
    void saveConfig_clampsMaxKeyFactsToPersistedRange() {
        assertClamp("maxKeyFacts", 0, 5);
        assertClamp("maxKeyFacts", 3, 5);
        assertClamp("maxKeyFacts", 50, 50);
        assertClamp("maxKeyFacts", 200, 100);
    }

    @Test
    void saveConfig_clampsSummaryMaxLengthToPersistedRange() {
        assertClamp("summaryMaxLength", 50, 100);
        assertClamp("summaryMaxLength", 500, 500);
        assertClamp("summaryMaxLength", 5000, 2000);
    }

    @Test
    void saveConfig_clampsOtherNumericFieldsAndKeepsDefaults() {
        CapturingPort port = new CapturingPort();
        MemoryConfigService service = new MemoryConfigService(port);

        // compressionThreshold 上限 12,输入 99 会被钳到 12;recent_rounds_keep 上限 10,输入 0 被钳到下限 1
        MemoryConfig input = new MemoryConfig(true, "gpt-4o", 0, 99, 10, 1500);
        MemoryConfig saved = service.saveConfig(USER_ID, input);

        assertEquals(true, saved.getEnabled());
        assertEquals("gpt-4o", saved.getSummaryModel());
        assertEquals(1, saved.getRecentRoundsKeep());
        assertEquals(12, saved.getCompressionThreshold());
        assertEquals(10, saved.getMaxKeyFacts());
        assertEquals(1500, saved.getSummaryMaxLength());
        assertEquals(USER_ID, port.lastSavedUserId);
        assertEquals(saved, port.lastSavedConfig);
    }

    @Test
    void getConfig_preservesPersistedValuesAcrossFullValidRange() {
        MemoryConfig persisted = new MemoryConfig(false, "gpt-4o", 10, 12, 100, 2000);
        MemoryConfigPort port = stubPort(persisted, null);

        MemoryConfig config = new MemoryConfigService(port).getConfig(USER_ID);

        assertEquals(false, config.getEnabled());
        assertEquals(10, config.getRecentRoundsKeep());
        assertEquals(12, config.getCompressionThreshold());
        assertEquals(100, config.getMaxKeyFacts());
        assertEquals(2000, config.getSummaryMaxLength());
    }

    private void assertClamp(String field, int input, int expectedValue) {
        CapturingPort port = new CapturingPort();
        MemoryConfigService service = new MemoryConfigService(port);

        MemoryConfig cfg = baseValidConfig();
        switch (field) {
            case "maxKeyFacts" -> cfg.setMaxKeyFacts(input);
            case "summaryMaxLength" -> cfg.setSummaryMaxLength(input);
            default -> throw new IllegalArgumentException("unsupported field: " + field);
        }

        MemoryConfig saved = service.saveConfig(USER_ID, cfg);
        int actual = "maxKeyFacts".equals(field)
                ? saved.getMaxKeyFacts()
                : saved.getSummaryMaxLength();

        assertEquals(expectedValue, actual,
                "field=" + field + " input=" + input + " should clamp to " + expectedValue);
    }

    private MemoryConfig baseValidConfig() {
        return new MemoryConfig(true, "", 4, 5, 20, 300);
    }

    private static MemoryConfigPort stubPort(MemoryConfig findByUserIdResult, MemoryConfig saveResult) {
        return new MemoryConfigPort() {
            @Override
            public MemoryConfig findByUserId(Long userId) {
                return findByUserIdResult;
            }

            @Override
            public MemoryConfig save(Long userId, MemoryConfig config) {
                return saveResult != null ? saveResult : config;
            }
        };
    }

    /**
     * 捕获 save 入参,用于断言"传给 port 的就是 sanitize 后的结果"。
     */
    private static class CapturingPort implements MemoryConfigPort {
        Long lastSavedUserId;
        MemoryConfig lastSavedConfig;

        @Override
        public MemoryConfig findByUserId(Long userId) {
            return null;
        }

        @Override
        public MemoryConfig save(Long userId, MemoryConfig config) {
            this.lastSavedUserId = userId;
            this.lastSavedConfig = config;
            return config;
        }
    }
}
