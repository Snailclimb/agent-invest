ALTER TABLE knowledge_skill
    ADD COLUMN IF NOT EXISTS source_skill_id BIGINT REFERENCES knowledge_skill(id) ON DELETE SET NULL;

ALTER TABLE knowledge_skill
    DROP CONSTRAINT IF EXISTS knowledge_skill_name_key;

CREATE UNIQUE INDEX IF NOT EXISTS uk_knowledge_skill_system_name
    ON knowledge_skill(name)
    WHERE user_id IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_knowledge_skill_user_name
    ON knowledge_skill(user_id, name)
    WHERE user_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_knowledge_skill_source
    ON knowledge_skill(source_skill_id)
    WHERE source_skill_id IS NOT NULL;
