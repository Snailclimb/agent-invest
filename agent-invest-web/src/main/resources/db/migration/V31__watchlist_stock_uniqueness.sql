-- 不自动删除重复持仓，以免丢失成本价/持仓量；如存量重复，迁移明确失败并由管理员合并。
CREATE UNIQUE INDEX IF NOT EXISTS uk_watchlist_stock_group_code ON watchlist_stock (group_id, stock_code);
