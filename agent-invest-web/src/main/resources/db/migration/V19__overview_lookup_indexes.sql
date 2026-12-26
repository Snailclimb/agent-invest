CREATE INDEX IF NOT EXISTS idx_analysis_session_user_created
    ON analysis_session(user_id, created_at DESC);
