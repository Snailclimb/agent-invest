ALTER TABLE alert_event
    ADD COLUMN IF NOT EXISTS delivery_retryable BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS delivery_retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS next_delivery_retry_at TIMESTAMP;

CREATE INDEX IF NOT EXISTS idx_alert_event_delivery_retry
    ON alert_event(next_delivery_retry_at, created_at)
    WHERE delivered = FALSE AND delivery_retryable = TRUE;
