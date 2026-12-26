ALTER TABLE llm_usage_log
    ADD COLUMN request_kind VARCHAR(32) NOT NULL DEFAULT 'LEGACY',
    ADD COLUMN record_scope VARCHAR(32) NOT NULL DEFAULT 'LEGACY_UNKNOWN',
    ADD COLUMN request_id VARCHAR(50),
    ADD COLUMN call_id VARCHAR(50),
    ADD COLUMN attempt_count INT,
    ADD COLUMN failed_attempt_count INT;

-- 历史记录混合角色汇总与直调，无法仅凭 role 推断粒度或真实尝试次数。
ALTER TABLE llm_usage_log ADD CONSTRAINT ck_llm_usage_attempt_counts CHECK (
    (attempt_count IS NULL AND failed_attempt_count IS NULL)
    OR (attempt_count IS NOT NULL AND failed_attempt_count IS NOT NULL
        AND attempt_count >= 0 AND failed_attempt_count >= 0
        AND failed_attempt_count <= attempt_count)
);

CREATE INDEX idx_usage_log_request ON llm_usage_log(request_id) WHERE request_id IS NOT NULL;
CREATE UNIQUE INDEX idx_usage_log_request_call ON llm_usage_log(call_id)
    WHERE record_scope = 'REQUEST_CALL';
