-- 会话软删除：deleted_at 为 NULL 表示未删除
ALTER TABLE conversations ADD COLUMN deleted_at DATETIME(6) NULL;
CREATE INDEX ix_conversations_deleted ON conversations(work_id, deleted_at);
