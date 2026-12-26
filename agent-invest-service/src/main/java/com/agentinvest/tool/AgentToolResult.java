package com.agentinvest.tool;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;

/**
 * AgentScope 工具结果工厂，确保成功和失败状态不会被默认值混淆。
 */
public final class AgentToolResult {

    private AgentToolResult() {
    }

    public static ToolResultBlock success(String text) {
        return ToolResultBlock.text(text).withState(ToolResultState.SUCCESS);
    }

    public static ToolResultBlock error(String text) {
        return ToolResultBlock.text(text).withState(ToolResultState.ERROR);
    }
}
