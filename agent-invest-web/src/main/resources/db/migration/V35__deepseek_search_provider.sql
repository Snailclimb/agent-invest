ALTER TABLE news_search_config ADD COLUMN deepseek_api_key_encrypted VARCHAR(800);

COMMENT ON COLUMN news_search_config.default_provider IS '默认搜索 Provider: BOCHA / TAVILY / DEEPSEEK / AUTO';
COMMENT ON COLUMN strategy.search_provider IS '资讯搜索 Provider: BOCHA / TAVILY / DEEPSEEK / AUTO';
