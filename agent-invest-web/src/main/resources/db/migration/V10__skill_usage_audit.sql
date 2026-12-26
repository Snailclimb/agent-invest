-- V10: Skill 使用审计表
-- 记录每个角色在每次分析会话中对每个 Skill 的真实使用情况

CREATE TABLE IF NOT EXISTS session_skill_usage_audit (
    id                  BIGSERIAL PRIMARY KEY,
    session_id          VARCHAR(50) NOT NULL,
    role_code           VARCHAR(30) NOT NULL,
    skill_id            BIGINT NOT NULL,
    skill_name          VARCHAR(100) NOT NULL,
    skill_version       INT NOT NULL,
    agent_skill_id      VARCHAR(100),
    source              VARCHAR(50),
    priority            INT,
    injection_mode      VARCHAR(20) NOT NULL,
    registered          BOOLEAN NOT NULL DEFAULT FALSE,
    load_requested      BOOLEAN NOT NULL DEFAULT FALSE,
    load_succeeded      BOOLEAN,
    load_tool_call_id   VARCHAR(100),
    load_path           VARCHAR(200),
    referenced_in_output BOOLEAN,
    applied_steps       JSONB DEFAULT '[]'::JSONB,
    missing_reason      VARCHAR(500),
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(session_id, role_code, skill_id)
);

CREATE INDEX IF NOT EXISTS idx_skill_audit_session ON session_skill_usage_audit(session_id);
CREATE INDEX IF NOT EXISTS idx_skill_audit_skill ON session_skill_usage_audit(skill_id);
