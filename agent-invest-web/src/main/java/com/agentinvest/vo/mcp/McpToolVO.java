package com.agentinvest.vo.mcp;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

@Data
@Builder
public class McpToolVO {
    private String name;
    private String description;
    private Map<String, Object> inputSchema;
    /** 暴露给 Agent 的工具名 mcp_{serverId}_{toolName} */
    private String exposedName;
    /** 远端声明仅用于展示，不能作为权限依据。 */
    private Boolean remoteReadOnlyHint;
    /** 是否已由当前用户在本地显式授权。 */
    private Boolean allowed;
}
