-- 分析观点结构化快照
CREATE TABLE IF NOT EXISTS analysis_verdict (
    id BIGSERIAL PRIMARY KEY,
    session_id VARCHAR(50) NOT NULL REFERENCES analysis_session(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    stock_code VARCHAR(10) NOT NULL,
    stock_name VARCHAR(50),
    strategy_id BIGINT REFERENCES strategy(id),
    analysis_mode VARCHAR(20),

    stance VARCHAR(20) NOT NULL,
    action VARCHAR(20),
    confidence NUMERIC(5, 2),
    horizon_days INT NOT NULL DEFAULT 5,

    entry_price NUMERIC(12, 4),
    target_price NUMERIC(12, 4),
    stop_loss_price NUMERIC(12, 4),

    core_thesis TEXT,
    risk_points JSONB,
    watch_points JSONB,
    data_snapshot JSONB,
    extraction_status VARCHAR(20) NOT NULL DEFAULT 'SUCCESS',
    extraction_error TEXT,

    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(session_id)
);

CREATE INDEX IF NOT EXISTS idx_analysis_verdict_user_created
    ON analysis_verdict(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_analysis_verdict_stock_created
    ON analysis_verdict(stock_code, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_analysis_verdict_strategy
    ON analysis_verdict(strategy_id);

-- 分析验证结果
CREATE TABLE IF NOT EXISTS analysis_verification (
    id BIGSERIAL PRIMARY KEY,
    verdict_id BIGINT NOT NULL REFERENCES analysis_verdict(id) ON DELETE CASCADE,
    session_id VARCHAR(50) NOT NULL REFERENCES analysis_session(id),
    user_id BIGINT NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    stock_code VARCHAR(10) NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    verify_at TIMESTAMP NOT NULL,
    verified_at TIMESTAMP,

    entry_price NUMERIC(12, 4),
    close_price NUMERIC(12, 4),
    max_price NUMERIC(12, 4),
    min_price NUMERIC(12, 4),
    return_pct NUMERIC(8, 4),
    benchmark_return_pct NUMERIC(8, 4),
    excess_return_pct NUMERIC(8, 4),

    direction_hit BOOLEAN,
    target_hit BOOLEAN,
    stop_loss_hit BOOLEAN,
    score NUMERIC(5, 2),

    detail JSONB,
    error_message TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(verdict_id)
);

CREATE INDEX IF NOT EXISTS idx_analysis_verification_status_verify
    ON analysis_verification(status, verify_at);
CREATE INDEX IF NOT EXISTS idx_analysis_verification_user_created
    ON analysis_verification(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_analysis_verification_stock_created
    ON analysis_verification(stock_code, created_at DESC);
