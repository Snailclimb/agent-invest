ALTER TABLE llm_usage_log
ADD COLUMN IF NOT EXISTS fallback_used BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE llm_usage_log
ADD COLUMN IF NOT EXISTS usage_estimated BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE llm_usage_log
ADD COLUMN IF NOT EXISTS usage_method VARCHAR(32) NOT NULL DEFAULT 'CHAR_COUNT_ESTIMATE';

CREATE INDEX IF NOT EXISTS idx_usage_log_created
    ON llm_usage_log(created_at DESC);

CREATE INDEX IF NOT EXISTS idx_usage_log_quality_window
    ON llm_usage_log(created_at DESC, provider_id, model_name, agent_role);
