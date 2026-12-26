-- 保留历史记录的未知状态，不用 0 回填；明细均为 input/output 子集，不参与总量相加。
ALTER TABLE llm_usage_log
    ADD COLUMN cached_tokens INTEGER,
    ADD COLUMN cache_creation_tokens INTEGER,
    ADD COLUMN reasoning_tokens INTEGER,
    ADD COLUMN tool_use_prompt_tokens INTEGER;

COMMENT ON COLUMN llm_usage_log.cached_tokens IS '输入中的缓存命中 Token；NULL 为未采集/不完整，SDK 的 0 也可能为未上报';
COMMENT ON COLUMN llm_usage_log.cache_creation_tokens IS '输入中的缓存创建 Token；NULL 为未采集/不完整，SDK 的 0 也可能为未上报';
COMMENT ON COLUMN llm_usage_log.reasoning_tokens IS '输出中的推理 Token；NULL 为未采集/不完整，SDK 的 0 也可能为未上报';
COMMENT ON COLUMN llm_usage_log.tool_use_prompt_tokens IS '输入中的工具结果 Token；NULL 为未采集/不完整，SDK 的 0 也可能为未上报';

ALTER TABLE llm_usage_log ADD CONSTRAINT ck_llm_usage_token_breakdowns CHECK (
    (cached_tokens IS NULL OR (input_tokens IS NOT NULL AND cached_tokens BETWEEN 0 AND input_tokens))
    AND (cache_creation_tokens IS NULL OR (input_tokens IS NOT NULL AND cache_creation_tokens BETWEEN 0 AND input_tokens))
    AND (reasoning_tokens IS NULL OR (output_tokens IS NOT NULL AND reasoning_tokens BETWEEN 0 AND output_tokens))
    AND (tool_use_prompt_tokens IS NULL OR (input_tokens IS NOT NULL AND tool_use_prompt_tokens BETWEEN 0 AND input_tokens))
);
