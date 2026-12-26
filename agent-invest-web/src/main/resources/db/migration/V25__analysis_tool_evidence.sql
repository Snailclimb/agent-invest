ALTER TABLE analysis_session
    ADD COLUMN tool_evidence JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN analysis_session.tool_evidence IS
    '有界且已脱敏的 Agent 工具调用证据快照，仅由会话归属查询接口读取';
