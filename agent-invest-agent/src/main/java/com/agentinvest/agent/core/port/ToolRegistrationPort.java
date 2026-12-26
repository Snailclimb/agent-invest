package com.agentinvest.agent.core.port;

import java.util.List;

/**
 * Tool 注册端口（ACL）。
 * Agent 核心通过工具标识获取可执行工具，不直接依赖具体实现类。
 */
public interface ToolRegistrationPort {

    List<Object> resolveTools(List<String> toolIds);
}
