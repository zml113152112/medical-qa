-- =============================================================
-- V3__embedding_semantic_512.sql
-- 第三阶段（语义模型切换）：把 pgvector 列由 V1 的 1536 维改为中文语义模型维度
-- 目标模型：BAAI/bge-small-zh-v1.5（ONNX，512 维，本地 embedding-service 提供 /v1/embeddings）
-- 前置条件：init.sql -> V2 -> V1 已执行；本脚本在 V1 之后执行一次
-- 执行方式：psql -U medical_qa -d medical_qa -f sql/migration/V3__embedding_semantic_512.sql
-- ⚠ 一次性脚本：ALTER COLUMN ... USING NULL::vector(512) 会重写全表并清空已有向量，
--    必须在执行后调用 POST /api/v1/knowledge/vectorization/reindex 全量重建。
--    若回退到 local-hash（1536 维哈希向量），需把下方全部 512 改为 1536 重新执行并同步
--    medical.ai.embedding.provider / dimension 配置。
-- =============================================================

CREATE EXTENSION IF NOT EXISTS vector;

-- HNSW 索引依赖列类型，必须先删后建；视图 v_rag_eligible_chunks 不含 embedding 列，无需重建
DROP INDEX IF EXISTS idx_medical_chunk_embedding_hnsw;

ALTER TABLE medical_chunk
    ALTER COLUMN embedding TYPE vector(512)
    USING NULL::vector(512);

CREATE INDEX IF NOT EXISTS idx_medical_chunk_embedding_hnsw
    ON medical_chunk USING hnsw (embedding vector_cosine_ops);

COMMENT ON COLUMN medical_chunk.embedding IS
    'Embedding 向量（512 维，BAAI/bge-small-zh-v1.5 中文语义模型），删除文档时由外键级联清理向量索引行';

-- 清空旧向量空间后重置回填队列，避免旧状态阻断增量回填
UPDATE medical_chunk
SET embedding_status = 'NOT_INDEXED',
    indexed_time = NULL,
    update_time = now()
WHERE embedding_status IS DISTINCT FROM 'NOT_INDEXED' OR indexed_time IS NOT NULL;

-- 验收（可选）：
-- SELECT format_type(atttypid, atttypmod) FROM pg_attribute
-- WHERE attrelid = 'medical_chunk'::regclass AND attname = 'embedding';  -- vector(512)
-- SELECT count(*) FROM medical_chunk WHERE embedding IS NOT NULL;          -- 0，等待回填
