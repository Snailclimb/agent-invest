-- AES-GCM 密文包含盐、IV、认证标签和 Base64 膨胀，端点列需要为密文预留空间。
ALTER TABLE mcp_server_config
    ALTER COLUMN endpoint TYPE TEXT;

COMMENT ON COLUMN mcp_server_config.endpoint IS
    'AES-GCM 加密的 Streamable HTTP / SSE 端点 URL；应用启动时迁移历史明文';
COMMENT ON COLUMN mcp_server_config.env IS
    '值经 AES-GCM 加密的 STDIO 环境变量 JSON 对象；应用启动时迁移历史明文';
COMMENT ON COLUMN mcp_server_config.headers IS
    '值经 AES-GCM 加密的 HTTP 鉴权头 JSON 对象；应用启动时迁移历史明文';
