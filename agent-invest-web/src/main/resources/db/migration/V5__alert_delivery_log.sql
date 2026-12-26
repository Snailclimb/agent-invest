CREATE TABLE IF NOT EXISTS alert_delivery_log (
    id            BIGSERIAL PRIMARY KEY,
    event_id      BIGINT NOT NULL REFERENCES alert_event(id) ON DELETE CASCADE,
    rule_id       BIGINT REFERENCES alert_rule(id) ON DELETE SET NULL,
    user_id       BIGINT NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    stock_code    VARCHAR(20) NOT NULL,
    channel_id    VARCHAR(40) NOT NULL,
    status        VARCHAR(20) NOT NULL,
    attempts      INT NOT NULL DEFAULT 0,
    error_message TEXT,
    delivered_at  TIMESTAMP,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_alert_delivery_log_event ON alert_delivery_log(event_id);
CREATE INDEX IF NOT EXISTS idx_alert_delivery_log_user ON alert_delivery_log(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_alert_delivery_log_status ON alert_delivery_log(status, created_at DESC);
