-- AES-GCM ciphertext is longer than the original webhook/secret plaintext.
ALTER TABLE notification_config
    ALTER COLUMN feishu_webhook_url TYPE VARCHAR(1200),
    ALTER COLUMN feishu_secret TYPE VARCHAR(800),
    ALTER COLUMN wecom_webhook_url TYPE VARCHAR(1200);

COMMENT ON COLUMN notification_config.feishu_webhook_url IS '飞书 Webhook（应用层 AES-GCM 密文）';
COMMENT ON COLUMN notification_config.feishu_secret IS '飞书签名密钥（应用层 AES-GCM 密文）';
COMMENT ON COLUMN notification_config.wecom_webhook_url IS '企业微信 Webhook（应用层 AES-GCM 密文）';
