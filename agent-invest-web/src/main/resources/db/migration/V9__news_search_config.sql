-- =====================================================
-- News search global config
-- =====================================================

CREATE TABLE IF NOT EXISTS news_search_config (
    id BIGSERIAL PRIMARY KEY,
    config_key VARCHAR(50) NOT NULL UNIQUE,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    default_provider VARCHAR(20) NOT NULL DEFAULT 'BOCHA',
    bocha_api_key_encrypted VARCHAR(800),
    bocha_base_url VARCHAR(255) NOT NULL DEFAULT 'https://api.bocha.cn',
    tavily_api_key_encrypted VARCHAR(800),
    tavily_base_url VARCHAR(255) NOT NULL DEFAULT 'https://api.tavily.com',
    tavily_search_depth VARCHAR(30) NOT NULL DEFAULT 'basic',
    default_limit INT NOT NULL DEFAULT 10,
    max_limit INT NOT NULL DEFAULT 20,
    request_timeout_seconds INT NOT NULL DEFAULT 15,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_news_search_config_key ON news_search_config(config_key);

COMMENT ON TABLE news_search_config IS '全局资讯搜索配置';
COMMENT ON COLUMN news_search_config.default_provider IS '默认搜索 Provider: BOCHA / TAVILY / AUTO';
COMMENT ON COLUMN news_search_config.tavily_search_depth IS 'Tavily search_depth: basic / advanced / fast / ultra-fast';

INSERT INTO news_search_config (
    config_key,
    enabled,
    default_provider,
    bocha_base_url,
    tavily_base_url,
    tavily_search_depth,
    default_limit,
    max_limit,
    request_timeout_seconds
)
VALUES (
    'global',
    TRUE,
    'BOCHA',
    'https://api.bocha.cn',
    'https://api.tavily.com',
    'basic',
    10,
    20,
    15
)
ON CONFLICT (config_key) DO NOTHING;
