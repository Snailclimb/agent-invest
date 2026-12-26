ALTER TABLE mcp_server_config
    ADD COLUMN IF NOT EXISTS allowed_tools JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN mcp_server_config.allowed_tools IS
    '用户在本地显式批准可由 Agent 调用的远端工具名；远端 annotations 仅供展示';
