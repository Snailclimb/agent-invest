-- =====================================================
-- Strategy search provider
-- =====================================================

ALTER TABLE strategy
    ADD COLUMN IF NOT EXISTS search_provider VARCHAR(20) NOT NULL DEFAULT 'BOCHA';

COMMENT ON COLUMN strategy.search_provider IS '资讯搜索 Provider: BOCHA / TAVILY / AUTO';

