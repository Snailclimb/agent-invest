-- 旧版 PARTIAL 的方向来自关键词。旧版 SUCCESS 也可能借用了该方向，
-- 但原文缺失时无法证明这一点，保留方向合法的记录。只读取同用户、同股票的原文。
WITH sources AS (
    SELECT v.id, v.extraction_status, v.stance,
           CASE WHEN jsonb_typeof(s.outputs #> '{agentOutputs,PORTFOLIO_MANAGER,fullOutput}') = 'string'
               THEN nullif(btrim(s.outputs #>> '{agentOutputs,PORTFOLIO_MANAGER,fullOutput}', E' \t\n\r'), '')
           END AS body
    FROM analysis_verdict v
    LEFT JOIN analysis_session s
        ON s.id = v.session_id AND s.user_id = v.user_id AND s.stock_code = v.stock_code
    WHERE v.extraction_status IN ('SUCCESS', 'PARTIAL')
), claims AS MATERIALIZED (
    SELECT id, extraction_status, stance, body IS NOT NULL AS has_body,
           CASE WHEN regexp_count(body, '<verdict_json>') = 1
               THEN substring(body FROM '<verdict_json>(.*?)</verdict_json>')
           END AS payload
    FROM sources
), invalid AS (
    SELECT id
    FROM claims
    WHERE extraction_status = 'PARTIAL'
       OR upper(stance) NOT IN ('BULLISH', 'BEARISH', 'NEUTRAL')
       OR (has_body AND coalesce(
           -- 模型可能返回损坏的 JSON。先检查可解析性，再按提取器的规则归一化方向。
           CASE WHEN payload IS JSON OBJECT WITH UNIQUE KEYS AND pg_input_is_valid(payload, 'jsonb')
               THEN translate(upper(btrim(payload::jsonb ->> 'stance', E' \t\n\r\f')), '- ', '__')
           END, '') NOT IN (
               'BULLISH', 'BEARISH', 'NEUTRAL',
               'NEUTRAL_BULLISH', 'BULLISH_NEUTRAL', 'SLIGHTLY_BULLISH', 'WEAK_BULLISH',
               'NEUTRAL_BEARISH', 'BEARISH_NEUTRAL', 'SLIGHTLY_BEARISH', 'WEAK_BEARISH'
           ))
), retired AS (
    UPDATE analysis_verdict v
    SET extraction_status = 'FAILED', stance = 'UNKNOWN', action = NULL, confidence = NULL,
        extraction_error = '投资经理未给出有效的结构化方向',
        data_snapshot = coalesce(v.data_snapshot, '{}'::jsonb) || jsonb_build_object(
            'legacyStanceV36', jsonb_build_object(
                'stance', v.stance, 'action', v.action, 'confidence', v.confidence,
                'extractionStatus', v.extraction_status, 'extractionError', v.extraction_error,
                'qualityCheck', v.data_snapshot -> 'qualityCheck'),
            'qualityCheck', jsonb_build_object(
                'status', CASE WHEN v.data_snapshot #>> '{qualityCheck,status}' = 'CONFLICT'
                    THEN 'CONFLICT' ELSE 'INCOMPLETE' END,
                'missingRoles', v.data_snapshot #> '{qualityCheck,missingRoles}',
                'checks', v.data_snapshot #> '{qualityCheck,checks}',
                'structuredActionAccepted', false))
    FROM invalid
    WHERE v.id = invalid.id
    RETURNING v.id
)
-- 仅撤销本次降级的观点。保留行情、旧判分和旧诊断，递增版本阻止旧任务回写。
UPDATE analysis_verification t
SET status = 'SKIPPED', verified_at = NULL, direction_hit = NULL,
    target_hit = NULL, stop_loss_hit = NULL, score = NULL,
    error_message = '投资经理未给出有效的结构化方向',
    version = t.version + 1, updated_at = CURRENT_TIMESTAMP,
    detail = coalesce(t.detail, '{}'::jsonb) || jsonb_build_object(
        'legacyStanceV36', jsonb_build_object(
            'status', t.status, 'version', t.version, 'verifiedAt', t.verified_at,
            'directionHit', t.direction_hit, 'targetHit', t.target_hit,
            'stopLossHit', t.stop_loss_hit, 'score', t.score, 'errorMessage', t.error_message))
FROM retired
WHERE t.verdict_id = retired.id;
