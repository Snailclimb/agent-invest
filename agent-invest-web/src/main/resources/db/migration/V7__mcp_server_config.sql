-- =====================================================
-- MCP Server 配置 (Model Context Protocol)
-- V7 迁移
-- =====================================================

-- MCP 服务配置表
CREATE TABLE IF NOT EXISTS mcp_server_config (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    name            VARCHAR(100) NOT NULL,
    description     TEXT,
    transport       VARCHAR(20) NOT NULL DEFAULT 'STREAMABLE_HTTP',
    endpoint        VARCHAR(500),
    command         VARCHAR(255),
    args            JSONB,
    env             JSONB,
    headers         JSONB,
    request_timeout_ms INT NOT NULL DEFAULT 30000,
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    last_test_status VARCHAR(20),
    last_test_message TEXT,
    last_test_at    TIMESTAMP,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(user_id, name)
);

CREATE INDEX IF NOT EXISTS idx_mcp_server_user ON mcp_server_config(user_id);
CREATE INDEX IF NOT EXISTS idx_mcp_server_enabled ON mcp_server_config(enabled);

COMMENT ON COLUMN mcp_server_config.transport IS 'STREAMABLE_HTTP / SSE / STDIO';
COMMENT ON COLUMN mcp_server_config.endpoint IS 'Streamable HTTP / SSE 端点 URL';
COMMENT ON COLUMN mcp_server_config.command IS 'STDIO 启动命令（仅管理员或本地）';
COMMENT ON COLUMN mcp_server_config.args IS 'STDIO 启动参数 JSON 数组';
COMMENT ON COLUMN mcp_server_config.env IS 'STDIO 环境变量 JSON 对象';
COMMENT ON COLUMN mcp_server_config.headers IS 'HTTP 鉴权头 JSON 对象';

-- 策略表扩展：MCP 绑定
ALTER TABLE strategy
    ADD COLUMN IF NOT EXISTS mcp_servers JSONB,
    ADD COLUMN IF NOT EXISTS role_mcp_servers JSONB;

COMMENT ON COLUMN strategy.mcp_servers IS '策略级 MCP server id 数组（全角色生效）';
COMMENT ON COLUMN strategy.role_mcp_servers IS '按 Agent 角色绑定的 MCP server id，结构: {"RESEARCHER":[1,2],"TECHNICAL_ANALYST":[3]}';

-- MCP 工具调用日志（可选，最少持久化以便后续观察）
CREATE TABLE IF NOT EXISTS mcp_tool_call_log (
    id              BIGSERIAL PRIMARY KEY,
    session_id      VARCHAR(50),
    user_id         BIGINT,
    role_code       VARCHAR(40),
    server_id       BIGINT,
    server_name     VARCHAR(100),
    tool_name       VARCHAR(200),
    latency_ms      INT,
    success         BOOLEAN,
    error_message   TEXT,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_mcp_tool_log_session ON mcp_tool_call_log(session_id);
CREATE INDEX IF NOT EXISTS idx_mcp_tool_log_server ON mcp_tool_call_log(server_id);
CREATE INDEX IF NOT EXISTS idx_mcp_tool_log_created ON mcp_tool_call_log(created_at DESC);
