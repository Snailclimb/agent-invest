-- 新股票/检索词链路每次逻辑调用只写一条记录；不改写历史角色汇总或估算记录。
CREATE UNIQUE INDEX idx_usage_log_model_call ON llm_usage_log(call_id)
    WHERE record_scope = 'MODEL_CALL';

ALTER TABLE llm_usage_log ADD CONSTRAINT ck_llm_usage_model_call CHECK (
    record_scope <> 'MODEL_CALL' OR (
        call_id IS NOT NULL AND attempt_count IS NOT NULL AND failed_attempt_count IS NOT NULL
        AND request_kind IN ('STOCK_ANALYSIS', 'RESEARCH_QUERY')
    )
);
