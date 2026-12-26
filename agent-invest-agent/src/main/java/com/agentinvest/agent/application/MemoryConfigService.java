package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.MemoryConfig;
import com.agentinvest.agent.core.port.MemoryConfigPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 用户级记忆配置应用服务。
 */
@Service
@RequiredArgsConstructor
public class MemoryConfigService {

    private static final MemoryConfig DEFAULT_CONFIG =
            new MemoryConfig(true, "", 4, 5, 20, 300);

    private final MemoryConfigPort memoryConfigPort;

    public MemoryConfig getConfig(Long userId) {
        if (userId == null) {
            return copyDefault();
        }
        MemoryConfig config = memoryConfigPort.findByUserId(userId);
        if (config == null) {
            return copyDefault();
        }
        return sanitize(config);
    }

    public MemoryConfig saveConfig(Long userId, MemoryConfig config) {
        MemoryConfig safeConfig = sanitize(config);
        if (userId == null) {
            return safeConfig;
        }
        return memoryConfigPort.save(userId, safeConfig);
    }

    private MemoryConfig sanitize(MemoryConfig input) {
        MemoryConfig config = input == null ? copyDefault() : input.copy();
        if (config.getEnabled() == null) {
            config.setEnabled(true);
        }
        if (config.getSummaryModel() == null) {
            config.setSummaryModel("");
        }
        config.setRecentRoundsKeep(clamp(config.getRecentRoundsKeep(), 1, 10, 4));
        config.setCompressionThreshold(clamp(config.getCompressionThreshold(), 2, 12, 5));
        config.setMaxKeyFacts(clamp(config.getMaxKeyFacts(), 5, 100, 20));
        config.setSummaryMaxLength(clamp(config.getSummaryMaxLength(), 100, 2000, 300));
        return config;
    }

    private int clamp(Integer value, int min, int max, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        return Math.clamp(value, min, max);
    }

    private MemoryConfig copyDefault() {
        return DEFAULT_CONFIG.copy();
    }
}
