-- Backfill legacy copies that still follow the historical <system_name>_my convention.
UPDATE knowledge_skill AS copy
SET source_skill_id = system_skill.id
FROM knowledge_skill AS system_skill
WHERE copy.user_id IS NOT NULL
  AND copy.source_skill_id IS NULL
  AND system_skill.user_id IS NULL
  AND copy.name = system_skill.name || '_my';

-- One installed copy per user/system Skill, independent of the copy's editable display name.
CREATE UNIQUE INDEX IF NOT EXISTS uk_knowledge_skill_user_source
    ON knowledge_skill(user_id, source_skill_id)
    WHERE user_id IS NOT NULL AND source_skill_id IS NOT NULL;
