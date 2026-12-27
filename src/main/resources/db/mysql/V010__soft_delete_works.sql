-- 作品软删除：deleted_at 为 NULL 表示未删除
ALTER TABLE works ADD COLUMN deleted_at DATETIME(6) NULL;
CREATE INDEX ix_works_deleted ON works(deleted_at, updated_at, id);
