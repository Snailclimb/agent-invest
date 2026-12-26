-- Read-only V27 triage. A match is evidence for review, not proof of migration provenance.
WITH first_evidence AS (
    SELECT v.stock_code, v.data_snapshot, v.entry_price AS verdict_price,
           w.entry_price AS verification_price, w.status,
           quote.stock_code AS evidence_stock, quote.price AS evidence_price
    FROM analysis_verdict v
    JOIN analysis_verification w ON w.verdict_id = v.id
    JOIN analysis_session s ON s.id = v.session_id
    CROSS JOIN LATERAL (
        SELECT substring(item ->> 'output'
                         FROM '\*\*股票\*\*[:：][^（(]*[（(]((?:sh|sz|bj)?[0-9]{6})[）)]') AS stock_code,
               substring(item ->> 'output'
                         FROM '\*\*最新价\*\*[[:space:]]*[:：][[:space:]]*([0-9]+([.][0-9]+)?)')::numeric AS price
        FROM jsonb_array_elements(CASE WHEN jsonb_typeof(s.tool_evidence) = 'array'
                                       THEN s.tool_evidence ELSE '[]'::jsonb END)
             WITH ORDINALITY AS evidence(item, position)
        WHERE item ->> 'toolName' = 'get_stock_quote'
          AND item ->> 'status' = 'SUCCESS'
          AND item ->> 'output' ~ '\*\*最新价\*\*[[:space:]]*[:：][[:space:]]*[0-9]+([.][0-9]+)?'
        ORDER BY position
        LIMIT 1
    ) quote
    WHERE quote.price > 0 AND quote.price <= 99999999.9999
), classified AS (
    SELECT status,
           (data_snapshot ->> 'quoteSource' = 'toolEvidence'
                AND verdict_price = evidence_price AND verification_price = evidence_price) AS matches_v27_shape,
           (CASE WHEN length(evidence_stock) = length(stock_code) THEN lower(evidence_stock) <> lower(stock_code)
                 ELSE right(lower(evidence_stock), 6) <> right(lower(stock_code), 6)
            END) AS wrong_stock,
           evidence_stock IS NULL AS unknown_stock,
           data_snapshot ->> 'referencePriceBasis' = 'LIVE_QUOTE' AS conflicting_basis
    FROM first_evidence
)
SELECT status, count(*) AS rows_with_price_evidence,
       count(*) FILTER (WHERE wrong_stock) AS wrong_stock_first,
       count(*) FILTER (WHERE matches_v27_shape) AS tool_price_matches,
       count(*) FILTER (WHERE matches_v27_shape AND wrong_stock) AS wrong_stock_matches,
       count(*) FILTER (WHERE matches_v27_shape AND unknown_stock) AS unknown_stock_matches,
       count(*) FILTER (WHERE matches_v27_shape AND conflicting_basis) AS conflicting_basis_matches
FROM classified
GROUP BY status
ORDER BY status;
