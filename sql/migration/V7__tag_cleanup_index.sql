-- =============================================================
-- V7：无引用自动标签清理所需的关联表索引（幂等）
-- 清理查询：medical_tag.tag_code LIKE 'COLLECT_%' AND NOT EXISTS (SELECT 1 FROM medical_document_tag dt WHERE dt.tag_id = medical_tag.id)
-- 关联表按 tag_id 反查引用需要索引；同时加速标签删除前的引用检查。
-- =============================================================
CREATE INDEX IF NOT EXISTS idx_doc_tag_tag ON medical_document_tag (tag_id);
