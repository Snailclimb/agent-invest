-- =====================================================
-- 股票预警相关表
-- =====================================================

CREATE TABLE IF NOT EXISTS alert_rule (
    id               BIGSERIAL PRIMARY KEY,
    user_id          BIGINT NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    stock_code       VARCHAR(20) NOT NULL,
    stock_name       VARCHAR(80),
    rule_type        VARCHAR(30) NOT NULL,
    condition_type   VARCHAR(30) NOT NULL,
    target_value     NUMERIC(18, 6),
    enabled          BOOLEAN NOT NULL DEFAULT TRUE,
    triggered        BOOLEAN NOT NULL DEFAULT FALSE,
    triggered_at     TIMESTAMP,
    triggered_value  NUMERIC(18, 6),
    repeatable       BOOLEAN NOT NULL DEFAULT FALSE,
    cooldown_minutes INT NOT NULL DEFAULT 30,
    remark           VARCHAR(255),
    expire_at        TIMESTAMP,
    created_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_alert_rule_user ON alert_rule(user_id);
CREATE INDEX IF NOT EXISTS idx_alert_rule_stock ON alert_rule(stock_code);
CREATE INDEX IF NOT EXISTS idx_alert_rule_scan ON alert_rule(enabled, triggered, rule_type, stock_code);

CREATE TABLE IF NOT EXISTS alert_event (
    id              BIGSERIAL PRIMARY KEY,
    rule_id         BIGINT REFERENCES alert_rule(id) ON DELETE SET NULL,
    user_id         BIGINT NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    stock_code      VARCHAR(20) NOT NULL,
    stock_name      VARCHAR(80),
    rule_type       VARCHAR(30) NOT NULL,
    title           VARCHAR(120) NOT NULL,
    message         TEXT,
    current_value   NUMERIC(18, 6),
    threshold_value NUMERIC(18, 6),
    severity        VARCHAR(20) NOT NULL DEFAULT 'MEDIUM',
    delivered       BOOLEAN NOT NULL DEFAULT FALSE,
    delivered_at    TIMESTAMP,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_alert_event_user ON alert_event(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_alert_event_rule ON alert_event(rule_id);
