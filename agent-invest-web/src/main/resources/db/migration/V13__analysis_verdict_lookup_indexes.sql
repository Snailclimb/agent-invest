CREATE INDEX IF NOT EXISTS idx_analysis_verdict_user_stock_created
    ON analysis_verdict(user_id, stock_code, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_analysis_verdict_mode_created
    ON analysis_verdict(analysis_mode, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_analysis_verification_session
    ON analysis_verification(session_id);
