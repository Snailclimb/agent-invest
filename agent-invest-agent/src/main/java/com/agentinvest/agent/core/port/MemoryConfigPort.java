package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.MemoryConfig;

/**
 * 用户记忆配置持久化端口。
 */
public interface MemoryConfigPort {

    MemoryConfig findByUserId(Long userId);

    MemoryConfig save(Long userId, MemoryConfig config);
}
