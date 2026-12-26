-- =====================================================
-- AgentInvest V1 基础数据库结构
-- PostgreSQL 16
-- 包含：pg_trgm 扩展、表结构、索引、初始数据
-- 注意：ALTER DATABASE ... SET pg_trgm.similarity_threshold 不能在事务中执行，
--       已放入 sql/docker-entrypoint/01-extensions.sql 由容器首次初始化时处理
-- =====================================================

-- 启用 pg_trgm 扩展
-- Docker 环境由 01-extensions.sql 提前执行，此处作为非 Docker 环境（云数据库/CI）的兜底保障
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- =====================================================
-- 用户表
-- =====================================================
CREATE TABLE IF NOT EXISTS "user" (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(50) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    email VARCHAR(100),
    nickname VARCHAR(50),
    avatar VARCHAR(255),
    role VARCHAR(20) NOT NULL DEFAULT 'USER',
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_user_username ON "user"(username);
CREATE INDEX IF NOT EXISTS idx_user_email ON "user"(email);

-- =====================================================
-- 策略相关表
-- =====================================================
CREATE TABLE IF NOT EXISTS strategy (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES "user"(id),
    name VARCHAR(100) NOT NULL,
    description TEXT,
    analysis_mode VARCHAR(20) NOT NULL DEFAULT 'PIPELINE',
    default_llm_config JSONB,
    debate_config JSONB,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_strategy_user ON strategy(user_id);
CREATE INDEX IF NOT EXISTS idx_strategy_default ON strategy(user_id, is_default);

CREATE TABLE IF NOT EXISTS strategy_agent_config (
    id BIGSERIAL PRIMARY KEY,
    strategy_id BIGINT NOT NULL REFERENCES strategy(id) ON DELETE CASCADE,
    agent_role VARCHAR(50) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    custom_prompt TEXT,
    llm_config JSONB,
    priority INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_strategy_agent_strategy ON strategy_agent_config(strategy_id);
CREATE INDEX IF NOT EXISTS idx_strategy_agent_role ON strategy_agent_config(agent_role);

-- =====================================================
-- 自选股相关表
-- =====================================================
CREATE TABLE IF NOT EXISTS watchlist_group (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES "user"(id),
    group_name VARCHAR(100) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_watchlist_group_user ON watchlist_group(user_id);

CREATE TABLE IF NOT EXISTS watchlist_stock (
    id BIGSERIAL PRIMARY KEY,
    group_id BIGINT NOT NULL REFERENCES watchlist_group(id) ON DELETE CASCADE,
    stock_code VARCHAR(10) NOT NULL,
    stock_name VARCHAR(50),
    notes TEXT,
    cost_price NUMERIC(12, 4),
    volume BIGINT,
    alert_change_percent NUMERIC(8, 4),
    alert_price NUMERIC(12, 4),
    added_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_watchlist_stock_group ON watchlist_stock(group_id);
CREATE INDEX IF NOT EXISTS idx_watchlist_stock_code ON watchlist_stock(stock_code);

-- =====================================================
-- 分析会话记录表
-- =====================================================
CREATE TABLE IF NOT EXISTS analysis_session (
    id VARCHAR(50) PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES "user"(id),
    stock_code VARCHAR(10) NOT NULL,
    stock_name VARCHAR(50),
    strategy_id BIGINT REFERENCES strategy(id),
    user_query TEXT,
    session_status VARCHAR(20) NOT NULL DEFAULT 'CREATED',
    analysis_mode VARCHAR(20) NOT NULL DEFAULT 'PIPELINE',
    outputs JSONB,
    debate_history JSONB,
    total_tokens INT DEFAULT 0,
    total_cost NUMERIC(10, 4) DEFAULT 0,
    started_at TIMESTAMP,
    completed_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_analysis_session_user ON analysis_session(user_id);
CREATE INDEX IF NOT EXISTS idx_analysis_session_stock ON analysis_session(stock_code);
CREATE INDEX IF NOT EXISTS idx_analysis_session_status ON analysis_session(session_status);
CREATE INDEX IF NOT EXISTS idx_analysis_session_created ON analysis_session(created_at DESC);

-- =====================================================
-- LLM 配置与消耗表
-- =====================================================
CREATE TABLE IF NOT EXISTS llm_provider_config (
    id BIGSERIAL PRIMARY KEY,
    provider_id VARCHAR(50) UNIQUE NOT NULL,
    provider_name VARCHAR(100) NOT NULL,
    model_name VARCHAR(100) NOT NULL,
    api_key_encrypted VARCHAR(500),
    base_url VARCHAR(255) NOT NULL,
    temperature NUMERIC(3, 2) DEFAULT 0.7,
    max_tokens INT DEFAULT 4096,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_llm_provider_active ON llm_provider_config(is_active);

CREATE TABLE IF NOT EXISTS llm_usage_log (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    session_id VARCHAR(50),
    agent_role VARCHAR(50),
    provider_id VARCHAR(50),
    model_name VARCHAR(100),
    input_tokens INT,
    output_tokens INT,
    cost_estimate NUMERIC(10, 4),
    duration_ms INT,
    status VARCHAR(20),
    error_message TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_usage_log_user ON llm_usage_log(user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_usage_log_session ON llm_usage_log(session_id);
CREATE INDEX IF NOT EXISTS idx_usage_log_provider ON llm_usage_log(provider_id, created_at);

-- =====================================================
-- 记忆系统表（V1 简化版，暂不使用 embedding）
-- =====================================================
CREATE TABLE IF NOT EXISTS memory (
    stock_code VARCHAR(10) PRIMARY KEY,
    summary TEXT,
    key_facts_count INT DEFAULT 0,
    rounds_count INT DEFAULT 0,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS key_facts (
    id BIGSERIAL PRIMARY KEY,
    stock_code VARCHAR(10) NOT NULL,
    content TEXT NOT NULL,
    type VARCHAR(20),
    source_agent VARCHAR(50),
    source_session VARCHAR(50),
    importance_score NUMERIC(3, 2) DEFAULT 0.5,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_key_facts_content_trgm ON key_facts USING gin (content gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_key_facts_stock ON key_facts(stock_code);
CREATE INDEX IF NOT EXISTS idx_key_facts_type ON key_facts(type);

CREATE TABLE IF NOT EXISTS recent_rounds (
    id BIGSERIAL PRIMARY KEY,
    stock_code VARCHAR(10) NOT NULL,
    round_number INT NOT NULL,
    session_id VARCHAR(50),
    agent_role VARCHAR(50) NOT NULL,
    core_thesis TEXT,
    full_output TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_recent_rounds_stock ON recent_rounds(stock_code, round_number DESC);
CREATE INDEX IF NOT EXISTS idx_recent_rounds_session ON recent_rounds(session_id);

CREATE TABLE IF NOT EXISTS memory_config (
    user_id BIGINT PRIMARY KEY REFERENCES "user"(id) ON DELETE CASCADE,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    summary_model VARCHAR(100),
    recent_rounds_keep INT NOT NULL DEFAULT 4,
    compression_threshold INT NOT NULL DEFAULT 5,
    max_key_facts INT NOT NULL DEFAULT 20,
    summary_max_length INT NOT NULL DEFAULT 300,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- =====================================================
-- 通知配置表（每用户一行）
-- =====================================================
CREATE TABLE IF NOT EXISTS notification_config (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    enabled             BOOLEAN NOT NULL DEFAULT FALSE,
    detail_url_template VARCHAR(512) DEFAULT '',
    feishu_enabled      BOOLEAN NOT NULL DEFAULT FALSE,
    feishu_webhook_url  VARCHAR(512) DEFAULT '',
    feishu_secret       VARCHAR(256) DEFAULT '',
    wecom_enabled       BOOLEAN NOT NULL DEFAULT FALSE,
    wecom_webhook_url   VARCHAR(512) DEFAULT '',
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(user_id)
);

-- =====================================================
-- 提示词模板表
-- =====================================================
CREATE TABLE IF NOT EXISTS prompt_template (
    id BIGSERIAL PRIMARY KEY,
    agent_role VARCHAR(50) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    name VARCHAR(100),
    content TEXT NOT NULL,
    variables JSONB,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    description TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (agent_role, version)
);

CREATE INDEX IF NOT EXISTS idx_prompt_template_role ON prompt_template(agent_role, is_active);

-- =====================================================
-- Hybrid 研报缓存表
-- =====================================================
CREATE TABLE IF NOT EXISTS research_report_cache (
    id BIGSERIAL PRIMARY KEY,
    stock_code VARCHAR(20) NOT NULL,
    stock_name VARCHAR(100),
    source VARCHAR(40) NOT NULL,
    title TEXT NOT NULL,
    summary TEXT,
    url TEXT,
    published_at TIMESTAMP,
    fetched_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    content_hash VARCHAR(64) NOT NULL,
    raw_payload JSONB
);

CREATE INDEX IF NOT EXISTS idx_research_cache_stock_time
    ON research_report_cache(stock_code, published_at DESC, fetched_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS idx_research_cache_unique
    ON research_report_cache(stock_code, source, content_hash);

-- =====================================================
-- 股票基础信息表
-- =====================================================
CREATE TABLE IF NOT EXISTS stock_basic (
    id BIGSERIAL PRIMARY KEY,
    ts_code VARCHAR(20) UNIQUE NOT NULL,
    symbol VARCHAR(10) NOT NULL,
    name VARCHAR(50) NOT NULL,
    area VARCHAR(20),
    industry VARCHAR(50),
    market VARCHAR(20),
    exchange VARCHAR(20),
    list_status VARCHAR(10) DEFAULT 'L',
    list_date DATE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_stock_basic_symbol ON stock_basic(symbol);
CREATE INDEX IF NOT EXISTS idx_stock_basic_name ON stock_basic(name);
CREATE INDEX IF NOT EXISTS idx_stock_basic_industry ON stock_basic(industry);

-- =====================================================
-- 初始数据
-- =====================================================

-- 初始化管理员账号，部署时请配置独立口令
INSERT INTO "user" (username, password_hash, email, nickname, role)
VALUES ('admin', '$2b$12$Tl95ghnjEq0cXHQLW6ao5uyFpXEmPiqNsvi8gGcLeq0oSU9LQQm66', 'admin@agentinvest.com', '管理员', 'ADMIN')
ON CONFLICT (username) DO NOTHING;

-- 插入默认策略
INSERT INTO strategy (user_id, name, description, analysis_mode, is_default)
SELECT id, '标准分析', '完整的五角色流水线分析', 'PIPELINE', TRUE
FROM "user" WHERE username = 'admin'
ON CONFLICT DO NOTHING;

-- 辩论模式策略
INSERT INTO strategy (user_id, name, description, analysis_mode, debate_config, is_default)
SELECT id, '多模型辩论', '多模型对抗辩论分析', 'DEBATE',
    '{"mode":"ADVERSARIAL","rounds":1,"maxInputTokensPerDebater":4000}'::JSONB, FALSE
FROM "user" WHERE username = 'admin'
ON CONFLICT DO NOTHING;

-- 插入默认LLM配置
INSERT INTO llm_provider_config (provider_id, provider_name, model_name, base_url, is_active, sort_order)
VALUES
    ('deepseek', 'DeepSeek', 'deepseek-v4-flash', 'https://api.deepseek.com', TRUE, 1),
    ('glm', '智谱AI', 'glm-5.1', 'https://open.bigmodel.cn/api/paas/v4', TRUE, 2),
    ('openai', 'OpenAI', 'gpt-5.4-mini', 'https://api.openai.com', FALSE, 3)
ON CONFLICT (provider_id) DO NOTHING;

-- 提示词模板由 PromptTemplateInitializer 在应用启动时写入，不由 Flyway 管理
