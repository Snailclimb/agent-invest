package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.port.ToolRegistrationPort;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;

import java.util.Collections;
import java.util.List;

public final class AgentScopeToolkitFactory {

    private AgentScopeToolkitFactory() {
    }

    public static Toolkit buildToolkit(ToolRegistrationPort toolRegistrationPort, List<String> toolIds) {
        return buildToolkit(toolRegistrationPort, toolIds, Collections.emptyList());
    }

    /**
     * 构建 Toolkit，并附加外部工具（如 MCP）。
     * 内置工具使用 {@link Toolkit#registerTool(Object)}（基于注解扫描），
     * 外部工具走 {@link Toolkit#registerAgentTool(AgentTool)}。
     *
     * 术语澄清：这里的“外部工具”是项目语义（MCP 等非 {@code @Tool} 注解工具），
     * 与 {@link Toolkit#isExternalTool(String)} 无关。后者委托 {@code ToolBase.isExternalTool()}，
     * 其标记来自 {@code @Tool(externalTool=true)} 注解，与注册通道（registerTool / registerAgentTool）无关。
     * 因此 MCP 工具经 registerAgentTool 注册后 isExternalTool 返回 false 是预期行为。
     * 基于 2.0.1 字节码：DynamicSkillMiddleware 与 SkillFilter 均不依赖 isExternalTool 路由，
     * 故该返回值不影响动态 Skill 路由（回归保护见 AgentScopeToolkitFactoryTest）。
     */
    public static Toolkit buildToolkit(ToolRegistrationPort toolRegistrationPort,
                                       List<String> toolIds,
                                       List<? extends AgentTool> externalTools) {
        // 项目内置工具均为行情/研报/新闻等只读查询，可使用 2.0.1 的并行工具调用。
        // MCP 等外部工具的副作用不可由本地可靠判定，存在任一外部工具时保守地保持串行。
        boolean parallel = externalTools == null || externalTools.isEmpty();
        Toolkit toolkit = new Toolkit(ToolkitConfig.builder().parallel(parallel).build());
        if (toolRegistrationPort != null && toolIds != null && !toolIds.isEmpty()) {
            toolRegistrationPort.resolveTools(toolIds).forEach(toolkit::registerTool);
        }
        if (externalTools != null) {
            for (AgentTool tool : externalTools) {
                if (tool != null) {
                    toolkit.registerAgentTool(tool);
                }
            }
        }
        return toolkit;
    }
}
