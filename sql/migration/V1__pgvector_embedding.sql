-- =============================================================
-- V1__pgvector_embedding.sql
-- 第三阶段（RAG 智能检索）启用向量检索时执行
-- 前置条件：已选定 Embedding 模型并确定向量维度（此处以 1536 维为例）
-- 执行方式：psql -U medical_qa -d medical_qa -f sql/migration/V1__pgvector_embedding.sql
-- ⚠ 一次性脚本，仅在首次向量化时执行一次：
--    下方 ALTER COLUMN ... USING NULL::vector(1536) 会重写全表并把已有 embedding 全部置为 NULL。
--    DDL 本身可重复执行，但已有向量数据会被清空，需重新回填；生产环境请加条件判断或先备份。
-- =============================================================

CREATE EXTENSION IF NOT EXISTS vector;

-- 第一阶段 embedding 为 TEXT 占位，此处转换为 vector 类型。
-- 注意：真实数据需先完成 Embedding 向量化回填，否则 [] 处需按实际向量写入。
ALTER TABLE medical_chunk
    ALTER COLUMN embedding TYPE vector(1536)
    USING NULL::vector(1536);

-- HNSW 向量索引（余弦距离），与 v_rag_eligible_chunks 视图配合做权限/状态过滤
CREATE INDEX IF NOT EXISTS idx_medical_chunk_embedding_hnsw
    ON medical_chunk USING hnsw (embedding vector_cosine_ops);

COMMENT ON COLUMN medical_chunk.embedding IS 'Embedding 向量（1536 维），删除文档时由外键级联清理向量索引行';

-- =============================================================
-- 后续阶段参考：向量检索示例（需配合审核状态过滤）
-- SELECT c.id, c.content, 1 - (c.embedding <=> :query_vector) AS score
-- FROM medical_chunk c
-- JOIN medical_document d ON d.id = c.document_id
-- WHERE d.review_status = 'APPROVED' AND d.status = 'PUBLISHED'
--   AND (d.expire_date IS NULL OR d.expire_date >= CURRENT_DATE)
-- ORDER BY c.embedding <=> :query_vector
-- LIMIT 10;
-- =============================================================
