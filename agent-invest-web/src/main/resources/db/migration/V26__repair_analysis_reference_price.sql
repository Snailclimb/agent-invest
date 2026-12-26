-- 历史版本曾优先采用模型输出的 entryPrice，可能覆盖分析时冻结行情。
-- 仅修复尚未验证且快照价格合法的任务，避免改动已完成验证的收益率和评分。
WITH pending_reference_prices AS MATERIALIZED (
    SELECT analysis_verdict.id AS verdict_id,
           trim(analysis_verdict.data_snapshot ->> 'quotePrice')::NUMERIC AS quote_price
    FROM analysis_verdict
    INNER JOIN analysis_verification
        ON analysis_verification.verdict_id = analysis_verdict.id
    WHERE analysis_verification.status = 'PENDING'
      AND jsonb_typeof(analysis_verdict.data_snapshot -> 'quotePrice') IN ('number', 'string')
      AND trim(analysis_verdict.data_snapshot ->> 'quotePrice') ~ '^[0-9]+([.][0-9]+)?$'
)
UPDATE analysis_verdict
SET entry_price = pending_reference_prices.quote_price
FROM pending_reference_prices
WHERE analysis_verdict.id = pending_reference_prices.verdict_id
  AND pending_reference_prices.quote_price > 0
  AND pending_reference_prices.quote_price <= 99999999.9999
  AND analysis_verdict.entry_price IS DISTINCT FROM pending_reference_prices.quote_price;

WITH pending_reference_prices AS MATERIALIZED (
    SELECT analysis_verification.id AS verification_id,
           trim(analysis_verdict.data_snapshot ->> 'quotePrice')::NUMERIC AS quote_price
    FROM analysis_verdict
    INNER JOIN analysis_verification
        ON analysis_verification.verdict_id = analysis_verdict.id
    WHERE analysis_verification.status = 'PENDING'
      AND jsonb_typeof(analysis_verdict.data_snapshot -> 'quotePrice') IN ('number', 'string')
      AND trim(analysis_verdict.data_snapshot ->> 'quotePrice') ~ '^[0-9]+([.][0-9]+)?$'
)
UPDATE analysis_verification
SET entry_price = pending_reference_prices.quote_price,
    updated_at = CURRENT_TIMESTAMP
FROM pending_reference_prices
WHERE analysis_verification.id = pending_reference_prices.verification_id
  AND pending_reference_prices.quote_price > 0
  AND pending_reference_prices.quote_price <= 99999999.9999
  AND analysis_verification.entry_price IS DISTINCT FROM pending_reference_prices.quote_price;
