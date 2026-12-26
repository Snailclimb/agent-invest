-- Skill 角色适用性过滤
ALTER TABLE knowledge_skill
ADD COLUMN IF NOT EXISTS applicable_roles JSONB DEFAULT '[]'::JSONB;

COMMENT ON COLUMN knowledge_skill.applicable_roles IS
'适用 Agent 角色列表。空数组表示全角色可用，如 ["RESEARCHER","PORTFOLIO_MANAGER"]';

-- 系统预置 Skill 角色分配
UPDATE knowledge_skill
SET applicable_roles = '["RESEARCHER","PORTFOLIO_MANAGER"]'::JSONB
WHERE name IN ('graham_value_investing', 'lynch_growth')
  AND user_id IS NULL;

UPDATE knowledge_skill
SET applicable_roles = '["TECHNICAL_ANALYST","PORTFOLIO_MANAGER"]'::JSONB
WHERE name = 'livermore_key_price'
  AND user_id IS NULL;

UPDATE knowledge_skill
SET applicable_roles = '["SENTIMENT_ANALYST","PORTFOLIO_MANAGER"]'::JSONB
WHERE tags ? 'SENTIMENT'
  AND user_id IS NULL;
