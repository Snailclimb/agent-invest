-- Docker PostgreSQL 首次初始化需执行的非事务操作
-- 注意：表结构 DDL 和初始数据由 Flyway 管理（classpath:db/migration/）
-- =====================================================

-- 启用 pg_trgm 扩展
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- 设置 pg_trgm 相似度阈值（ALTER DATABASE 不能在事务中执行，所以放在此处）
ALTER DATABASE agentinvest SET pg_trgm.similarity_threshold = 0.1;
