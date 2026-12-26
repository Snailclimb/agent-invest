ALTER TABLE alert_event ADD COLUMN initial_delivery_pending BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_alert_initial_delivery ON alert_event(id) WHERE initial_delivery_pending;
