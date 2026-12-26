ALTER TABLE llm_usage_log
    ADD COLUMN IF NOT EXISTS fallback_used BOOLEAN;

ALTER TABLE llm_usage_log
    ADD COLUMN IF NOT EXISTS usage_estimated BOOLEAN;

ALTER TABLE llm_usage_log
    ADD COLUMN IF NOT EXISTS usage_method VARCHAR(32);

UPDATE llm_usage_log
SET fallback_used = FALSE
WHERE fallback_used IS NULL;

UPDATE llm_usage_log
SET usage_estimated = TRUE
WHERE usage_estimated IS NULL;

UPDATE llm_usage_log
SET usage_method = 'CHAR_COUNT_ESTIMATE'
WHERE usage_method IS NULL OR usage_method = '';

ALTER TABLE llm_usage_log
    ALTER COLUMN fallback_used SET DEFAULT FALSE,
    ALTER COLUMN fallback_used SET NOT NULL,
    ALTER COLUMN usage_estimated SET DEFAULT TRUE,
    ALTER COLUMN usage_estimated SET NOT NULL,
    ALTER COLUMN usage_method SET DEFAULT 'CHAR_COUNT_ESTIMATE',
    ALTER COLUMN usage_method SET NOT NULL;

DROP INDEX IF EXISTS idx_usage_log_created;
