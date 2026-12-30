-- 标签规范治理：支持大小写不敏感的名称去重查询（lower(tag_name) = ?）
CREATE INDEX IF NOT EXISTS idx_tag_name_lower ON medical_tag (lower(tag_name));
