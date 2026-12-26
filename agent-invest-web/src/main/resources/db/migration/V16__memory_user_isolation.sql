-- 为记忆数据补充用户隔离维度。
-- 旧 memory 只有 stock_code 维度，无法可靠拆分到多个用户，统一归属默认 admin。

ALTER TABLE memory ADD COLUMN user_id BIGINT;
ALTER TABLE key_facts ADD COLUMN user_id BIGINT;
ALTER TABLE recent_rounds ADD COLUMN user_id BIGINT;

UPDATE memory
SET user_id = COALESCE(
        (SELECT id FROM "user" WHERE username = 'admin' ORDER BY id LIMIT 1),
        (SELECT MIN(id) FROM "user")
    )
WHERE user_id IS NULL;

UPDATE key_facts k
SET user_id = s.user_id
FROM analysis_session s
WHERE k.source_session = s.id
  AND k.user_id IS NULL;

UPDATE key_facts
SET user_id = COALESCE(
        (SELECT id FROM "user" WHERE username = 'admin' ORDER BY id LIMIT 1),
        (SELECT MIN(id) FROM "user")
    )
WHERE user_id IS NULL;

UPDATE recent_rounds r
SET user_id = s.user_id
FROM analysis_session s
WHERE r.session_id = s.id
  AND r.user_id IS NULL;

UPDATE recent_rounds
SET user_id = COALESCE(
        (SELECT id FROM "user" WHERE username = 'admin' ORDER BY id LIMIT 1),
        (SELECT MIN(id) FROM "user")
    )
WHERE user_id IS NULL;

ALTER TABLE memory ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE key_facts ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE recent_rounds ALTER COLUMN user_id SET NOT NULL;

ALTER TABLE memory DROP CONSTRAINT IF EXISTS memory_pkey;
ALTER TABLE memory ADD CONSTRAINT memory_pkey PRIMARY KEY (user_id, stock_code);

ALTER TABLE memory
    ADD CONSTRAINT fk_memory_user FOREIGN KEY (user_id) REFERENCES "user"(id) ON DELETE CASCADE;
ALTER TABLE key_facts
    ADD CONSTRAINT fk_key_facts_user FOREIGN KEY (user_id) REFERENCES "user"(id) ON DELETE CASCADE;
ALTER TABLE recent_rounds
    ADD CONSTRAINT fk_recent_rounds_user FOREIGN KEY (user_id) REFERENCES "user"(id) ON DELETE CASCADE;

CREATE INDEX IF NOT EXISTS idx_key_facts_user_stock ON key_facts(user_id, stock_code);
CREATE INDEX IF NOT EXISTS idx_recent_rounds_user_stock ON recent_rounds(user_id, stock_code);

DROP INDEX IF EXISTS idx_key_facts_stock;
DROP INDEX IF EXISTS idx_recent_rounds_stock;
