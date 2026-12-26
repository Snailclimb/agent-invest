-- 结果快照 CAS 版本，不是执行者领取代次；历史记录从 0 开始，不重算结果。
ALTER TABLE analysis_verification
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
