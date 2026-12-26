package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import io.agentscope.core.tool.AgentTool;

import java.util.List;

/**
 * 外部工具解析端口（ACL）。
 *
 * 用于把策略绑定的外部工具（如 MCP）解析为可注册到 AgentScope Toolkit 的
 * {@link AgentTool} 列表。返回为空时表示当前角色没有外部工具。
 */
public interface ExternalToolResolverPort {

    List<AgentTool> resolveExternalTools(AnalysisContext context, AgentRole role);
}
