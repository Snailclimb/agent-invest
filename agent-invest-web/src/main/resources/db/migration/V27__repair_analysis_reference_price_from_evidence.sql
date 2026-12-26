-- V26 只能修复已写入 verdict.data_snapshot.quotePrice 的记录。
-- 部分历史会话未把行情回填到 AnalysisContext，但工具证据仍保存了分析时行情。
-- 仅从成功的首条 get_stock_quote 证据修复待验证记录，避免改变已结算结果。
WITH pending_evidence_prices AS MATERIALIZED (
    SELECT analysis_verdict.id AS verdict_id,
           quote_evidence.quote_price
    FROM analysis_verdict
    INNER JOIN analysis_verification
        ON analysis_verification.verdict_id = analysis_verdict.id
    INNER JOIN analysis_session
        ON analysis_session.id = analysis_verdict.session_id
    CROSS JOIN LATERAL (
        SELECT substring(
                   evidence_item ->> 'output'
                   FROM '\*\*最新价\*\*[[:space:]]*[:：][[:space:]]*([0-9]+([.][0-9]+)?)'
               )::NUMERIC AS quote_price
        FROM jsonb_array_elements(
                 CASE
                     WHEN jsonb_typeof(analysis_session.tool_evidence) = 'array'
                         THEN analysis_session.tool_evidence
                     ELSE '[]'::jsonb
                 END
             ) WITH ORDINALITY AS evidence(evidence_item, ordinal)
        WHERE evidence_item ->> 'toolName' = 'get_stock_quote'
          AND evidence_item ->> 'status' = 'SUCCESS'
          AND evidence_item ->> 'output'
              ~ '\*\*最新价\*\*[[:space:]]*[:：][[:space:]]*[0-9]+([.][0-9]+)?'
        ORDER BY ordinal
        LIMIT 1
    ) AS quote_evidence
    WHERE analysis_verification.status = 'PENDING'
      AND quote_evidence.quote_price > 0
      AND quote_evidence.quote_price <= 99999999.9999
)
UPDATE analysis_verdict
SET entry_price = pending_evidence_prices.quote_price,
    data_snapshot = jsonb_set(
        jsonb_set(
            COALESCE(analysis_verdict.data_snapshot, '{}'::jsonb),
            '{quotePrice}',
            to_jsonb(pending_evidence_prices.quote_price),
            true
        ),
        '{quoteSource}',
        '"toolEvidence"'::jsonb,
        true
    )
FROM pending_evidence_prices
WHERE analysis_verdict.id = pending_evidence_prices.verdict_id
  AND analysis_verdict.entry_price IS DISTINCT FROM pending_evidence_prices.quote_price;

WITH pending_evidence_prices AS MATERIALIZED (
    SELECT analysis_verification.id AS verification_id,
           quote_evidence.quote_price
    FROM analysis_verdict
    INNER JOIN analysis_verification
        ON analysis_verification.verdict_id = analysis_verdict.id
    INNER JOIN analysis_session
        ON analysis_session.id = analysis_verdict.session_id
    CROSS JOIN LATERAL (
        SELECT substring(
                   evidence_item ->> 'output'
                   FROM '\*\*最新价\*\*[[:space:]]*[:：][[:space:]]*([0-9]+([.][0-9]+)?)'
               )::NUMERIC AS quote_price
        FROM jsonb_array_elements(
                 CASE
                     WHEN jsonb_typeof(analysis_session.tool_evidence) = 'array'
                         THEN analysis_session.tool_evidence
                     ELSE '[]'::jsonb
                 END
             ) WITH ORDINALITY AS evidence(evidence_item, ordinal)
        WHERE evidence_item ->> 'toolName' = 'get_stock_quote'
          AND evidence_item ->> 'status' = 'SUCCESS'
          AND evidence_item ->> 'output'
              ~ '\*\*最新价\*\*[[:space:]]*[:：][[:space:]]*[0-9]+([.][0-9]+)?'
        ORDER BY ordinal
        LIMIT 1
    ) AS quote_evidence
    WHERE analysis_verification.status = 'PENDING'
      AND quote_evidence.quote_price > 0
      AND quote_evidence.quote_price <= 99999999.9999
)
UPDATE analysis_verification
SET entry_price = pending_evidence_prices.quote_price,
    updated_at = CURRENT_TIMESTAMP
FROM pending_evidence_prices
WHERE analysis_verification.id = pending_evidence_prices.verification_id
  AND analysis_verification.entry_price IS DISTINCT FROM pending_evidence_prices.quote_price;
