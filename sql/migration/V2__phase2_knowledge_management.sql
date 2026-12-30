-- =============================================================
-- V2__phase2_knowledge_management.sql
-- 第二阶段（知识库管理）数据库升级脚本
-- 目标库：PostgreSQL 16（pgvector/pgvector:pg16），执行前置：sql/init.sql
-- 执行顺序：init.sql → V2（本脚本，第二阶段）→ V1__pgvector_embedding.sql（第三阶段向量化）
-- 执行方式：psql -h localhost -U medical_qa -d medical_qa -f sql/migration/V2__phase2_knowledge_management.sql
-- 设计说明：docs/phase2-database-design.md
-- 幂等性：全部使用 IF NOT EXISTS / CREATE OR REPLACE / DROP ... IF EXISTS，可重复执行
-- 兼容性：不修改第一阶段已有列的名称/类型/顺序；不触碰 medical_chunk.embedding 列
-- =============================================================

-- =============================================================
-- 1. sys_user：后台登录支撑
-- =============================================================
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS password_hash   VARCHAR(256);
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS last_login_time TIMESTAMP;
COMMENT ON COLUMN sys_user.password_hash IS '加盐哈希（BCrypt），禁止明文；不写入日志与审计 detail';
COMMENT ON COLUMN sys_user.last_login_time IS '最近登录时间';

-- =============================================================
-- 2. medical_document：解析 / 审核 / 发布 / 文件摘要 / 审计（17 列）
-- =============================================================
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS parse_status           VARCHAR(16)  NOT NULL DEFAULT 'NONE';
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS chunk_count            INT          NOT NULL DEFAULT 0;
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS current_parse_task_id  BIGINT;
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS file_hash              VARCHAR(64);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS file_type              VARCHAR(16);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS file_size              BIGINT;
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS review_by              VARCHAR(64);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS review_time            TIMESTAMP;
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS review_opinion         VARCHAR(1024);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS publish_by             VARCHAR(64);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS publish_time           TIMESTAMP;
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS offline_by             VARCHAR(64);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS offline_time           TIMESTAMP;
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS offline_reason         VARCHAR(1024);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS created_by             VARCHAR(64);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS updated_by             VARCHAR(64);
ALTER TABLE medical_document ADD COLUMN IF NOT EXISTS parse_error            VARCHAR(1024);

COMMENT ON COLUMN medical_document.parse_status IS '解析状态：NONE / PENDING / PARSING / PARSED / FAILED（派生冗余，真值以解析任务表为准）';
COMMENT ON COLUMN medical_document.chunk_count IS '当前切片数，解析完成后回填';
COMMENT ON COLUMN medical_document.current_parse_task_id IS '当前解析任务 ID，便于文档列表展示状态';
COMMENT ON COLUMN medical_document.file_hash IS '当前文件 SHA-256 摘要';
COMMENT ON COLUMN medical_document.file_type IS '当前文件类型：PDF / DOC / DOCX / TXT / HTML / XLS / XLSX';
COMMENT ON COLUMN medical_document.file_size IS '当前文件字节数';
COMMENT ON COLUMN medical_document.review_by IS '最近审核人（登录名，不存患者身份信息）';
COMMENT ON COLUMN medical_document.review_time IS '最近审核时间';
COMMENT ON COLUMN medical_document.review_opinion IS '最近审核意见';
COMMENT ON COLUMN medical_document.publish_by IS '发布人';
COMMENT ON COLUMN medical_document.publish_time IS '发布时间';
COMMENT ON COLUMN medical_document.offline_by IS '下线人';
COMMENT ON COLUMN medical_document.offline_time IS '下线时间';
COMMENT ON COLUMN medical_document.offline_reason IS '下线原因';
COMMENT ON COLUMN medical_document.created_by IS '创建人';
COMMENT ON COLUMN medical_document.updated_by IS '最近修改人';
COMMENT ON COLUMN medical_document.parse_error IS '最近解析失败原因（不暴露堆栈）';

-- CHECK 约束（先删后加保证幂等）
ALTER TABLE medical_document DROP CONSTRAINT IF EXISTS ck_medical_document_parse_status;
ALTER TABLE medical_document ADD CONSTRAINT ck_medical_document_parse_status
    CHECK (parse_status IN ('NONE', 'PENDING', 'PARSING', 'PARSED', 'FAILED'));
ALTER TABLE medical_document DROP CONSTRAINT IF EXISTS ck_medical_document_chunk_count;
ALTER TABLE medical_document ADD CONSTRAINT ck_medical_document_chunk_count CHECK (chunk_count >= 0);

CREATE INDEX IF NOT EXISTS idx_medical_document_create_time   ON medical_document (create_time DESC);
CREATE INDEX IF NOT EXISTS idx_medical_document_parse_status  ON medical_document (parse_status);

-- =============================================================
-- 3. medical_document_version：快照完整化（4 列）
-- =============================================================
ALTER TABLE medical_document_version ADD COLUMN IF NOT EXISTS file_hash    VARCHAR(64);
ALTER TABLE medical_document_version ADD COLUMN IF NOT EXISTS chunk_count  INT;
ALTER TABLE medical_document_version ADD COLUMN IF NOT EXISTS is_current   BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE medical_document_version ADD COLUMN IF NOT EXISTS update_time  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;

COMMENT ON COLUMN medical_document_version.file_hash IS '该版本对应原始文件 SHA-256';
COMMENT ON COLUMN medical_document_version.chunk_count IS '该版本切片数';
COMMENT ON COLUMN medical_document_version.is_current IS '是否当前版本，部分唯一索引保证每文档唯一';
COMMENT ON COLUMN medical_document_version.update_time IS '更新时间（is_current 切换时维护）';

-- 部分唯一索引：每个文档至多一个当前版本
CREATE UNIQUE INDEX IF NOT EXISTS uq_doc_version_current
    ON medical_document_version (document_id) WHERE is_current;

-- =============================================================
-- 4. medical_chunk：切片元数据与向量化状态（7 列）
--    注意：不修改 embedding 列，与 V1__pgvector_embedding.sql 兼容
-- =============================================================
ALTER TABLE medical_chunk ADD COLUMN IF NOT EXISTS token_count          INT;
ALTER TABLE medical_chunk ADD COLUMN IF NOT EXISTS overlap_token_count  INT;
ALTER TABLE medical_chunk ADD COLUMN IF NOT EXISTS section_path         VARCHAR(512);
ALTER TABLE medical_chunk ADD COLUMN IF NOT EXISTS context_meta         JSONB;
ALTER TABLE medical_chunk ADD COLUMN IF NOT EXISTS content_hash         VARCHAR(64);
ALTER TABLE medical_chunk ADD COLUMN IF NOT EXISTS embedding_status     VARCHAR(16) NOT NULL DEFAULT 'NOT_INDEXED';
ALTER TABLE medical_chunk ADD COLUMN IF NOT EXISTS indexed_time         TIMESTAMP;

COMMENT ON COLUMN medical_chunk.token_count IS '切片 Token 数（需求 8 章：500~800）';
COMMENT ON COLUMN medical_chunk.overlap_token_count IS '相邻切片重叠 Token 数（需求 8 章：80~120）';
COMMENT ON COLUMN medical_chunk.section_path IS '章节路径，如「第 2 章 / 2.1 临床表现」，切片不得跨医学主题合并';
COMMENT ON COLUMN medical_chunk.context_meta IS '重要上下文 JSONB：scope 适用范围 / contraindication 禁忌 / evidenceLevel 证据等级 / keywords';
COMMENT ON COLUMN medical_chunk.content_hash IS '切片内容 SHA-256，用于增量向量化与变更检测';
COMMENT ON COLUMN medical_chunk.embedding_status IS '向量化状态：NOT_INDEXED / INDEXED / FAILED（第三阶段使用）';
COMMENT ON COLUMN medical_chunk.indexed_time IS '向量化完成时间';

ALTER TABLE medical_chunk DROP CONSTRAINT IF EXISTS ck_medical_chunk_token_count;
ALTER TABLE medical_chunk ADD CONSTRAINT ck_medical_chunk_token_count CHECK (token_count IS NULL OR token_count BETWEEN 0 AND 4096);
ALTER TABLE medical_chunk DROP CONSTRAINT IF EXISTS ck_medical_chunk_overlap;
ALTER TABLE medical_chunk ADD CONSTRAINT ck_medical_chunk_overlap CHECK (overlap_token_count IS NULL OR overlap_token_count BETWEEN 0 AND 1024);
ALTER TABLE medical_chunk DROP CONSTRAINT IF EXISTS ck_medical_chunk_embedding_status;
ALTER TABLE medical_chunk ADD CONSTRAINT ck_medical_chunk_embedding_status
    CHECK (embedding_status IN ('NOT_INDEXED', 'INDEXED', 'FAILED'));

CREATE INDEX IF NOT EXISTS idx_medical_chunk_content_hash       ON medical_chunk (content_hash);
CREATE INDEX IF NOT EXISTS idx_medical_chunk_embedding_status  ON medical_chunk (embedding_status);
CREATE INDEX IF NOT EXISTS idx_medical_chunk_context_meta      ON medical_chunk USING gin (context_meta jsonb_path_ops);
CREATE INDEX IF NOT EXISTS idx_medical_chunk_section           ON medical_chunk (document_id, section_path);

-- 可选：PostgreSQL simple 配置全文索引（对中文分词效果有限，仅预留，默认不启用）
-- 第二阶段中文子串检索使用第一阶段已有的 idx_medical_chunk_content_trgm (pg_trgm GIN)；
-- 第三阶段按实际需求接入 Elasticsearch（需求 11 章）。
-- CREATE INDEX IF NOT EXISTS idx_medical_chunk_fts ON medical_chunk
--     USING gin (to_tsvector('simple', coalesce(title, '') || ' ' || content));

-- =============================================================
-- 5. medical_tag：补更新时间（需求 5.4 要求 2）
-- =============================================================
ALTER TABLE medical_tag ADD COLUMN IF NOT EXISTS update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;
COMMENT ON COLUMN medical_tag.update_time IS '更新时间（标签管理接口使用）';

-- =============================================================
-- 6. 新表 1：medical_document_file（原始文件元数据）
-- =============================================================
CREATE TABLE IF NOT EXISTS medical_document_file (
    id            BIGINT        PRIMARY KEY,
    document_id   BIGINT        NOT NULL,
    version_no    VARCHAR(32)   NOT NULL,
    file_name     VARCHAR(512)  NOT NULL,
    file_type     VARCHAR(16)   NOT NULL,
    mime_type     VARCHAR(128),
    file_size     BIGINT        NOT NULL,
    file_hash     VARCHAR(64)   NOT NULL,
    storage_type  VARCHAR(16)   NOT NULL DEFAULT 'LOCAL',
    storage_path  VARCHAR(1024) NOT NULL,
    parse_status  VARCHAR(16)   NOT NULL DEFAULT 'PENDING',
    parse_error   VARCHAR(1024),
    uploaded_by   VARCHAR(64),
    create_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_doc_file_document FOREIGN KEY (document_id) REFERENCES medical_document (id) ON DELETE CASCADE,
    CONSTRAINT uq_doc_file UNIQUE (document_id, file_hash),
    CONSTRAINT ck_doc_file_type CHECK (file_type IN ('PDF', 'DOC', 'DOCX', 'TXT', 'HTML', 'HTM', 'XLS', 'XLSX')),
    CONSTRAINT ck_doc_file_size CHECK (file_size > 0),
    CONSTRAINT ck_doc_file_storage CHECK (storage_type IN ('LOCAL', 'MINIO')),
    CONSTRAINT ck_doc_file_parse CHECK (parse_status IN ('PENDING', 'PARSING', 'PARSED', 'FAILED'))
);
COMMENT ON TABLE medical_document_file IS '原始知识文件元数据（SHA-256 去重、存储位置、解析状态），文件二进制不入库';
COMMENT ON COLUMN medical_document_file.storage_type IS 'LOCAL 本地磁盘 / MINIO 对象存储（后续接入）';
COMMENT ON COLUMN medical_document_file.file_hash IS 'SHA-256，同文档内唯一，跨文档重复由应用层返回 3011';
CREATE INDEX IF NOT EXISTS idx_doc_file_document      ON medical_document_file (document_id);
CREATE INDEX IF NOT EXISTS idx_doc_file_hash          ON medical_document_file (file_hash);
CREATE INDEX IF NOT EXISTS idx_doc_file_parse_status  ON medical_document_file (parse_status);

-- =============================================================
-- 7. 新表 2：medical_document_parse_task（异步解析任务，需求 8 章流程）
-- =============================================================
CREATE TABLE IF NOT EXISTS medical_document_parse_task (
    id            BIGINT       PRIMARY KEY,
    document_id   BIGINT       NOT NULL,
    file_id       BIGINT       NOT NULL,
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    stage         VARCHAR(32)  NOT NULL DEFAULT 'UPLOADED',
    progress      SMALLINT     NOT NULL DEFAULT 0,
    retry_count   SMALLINT     NOT NULL DEFAULT 0,
    max_retry     SMALLINT     NOT NULL DEFAULT 3,
    chunk_count   INT          NOT NULL DEFAULT 0,
    token_total   INT          NOT NULL DEFAULT 0,
    error_message VARCHAR(1024),
    start_time    TIMESTAMP,
    finish_time   TIMESTAMP,
    create_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_parse_task_document FOREIGN KEY (document_id) REFERENCES medical_document (id) ON DELETE CASCADE,
    CONSTRAINT fk_parse_task_file FOREIGN KEY (file_id) REFERENCES medical_document_file (id) ON DELETE CASCADE,
    CONSTRAINT ck_parse_task_status CHECK (status IN ('PENDING', 'PARSING', 'PARSED', 'FAILED')),
    CONSTRAINT ck_parse_task_stage CHECK (stage IN ('UPLOADED', 'TYPE_CHECK', 'PARSE', 'CLEAN', 'EXTRACT', 'CHUNK', 'DONE')),
    CONSTRAINT ck_parse_task_progress CHECK (progress BETWEEN 0 AND 100)
);
COMMENT ON TABLE medical_document_parse_task IS '异步文档解析任务：上传→类型检查→解析→清洗→结构化提取→切片';
COMMENT ON COLUMN medical_document_parse_task.stage IS '对应需求 8 章文档处理流程阶段';
COMMENT ON COLUMN medical_document_parse_task.error_message IS '失败原因，不向前端暴露堆栈';
CREATE INDEX IF NOT EXISTS idx_parse_task_document ON medical_document_parse_task (document_id);
CREATE INDEX IF NOT EXISTS idx_parse_task_status   ON medical_document_parse_task (status, create_time DESC);

-- =============================================================
-- 8. 新表 3：medical_document_review（审核记录，可追溯）
-- =============================================================
CREATE TABLE IF NOT EXISTS medical_document_review (
    id                   BIGINT       PRIMARY KEY,
    document_id          BIGINT       NOT NULL,
    version_no           VARCHAR(32)  NOT NULL,
    action               VARCHAR(32)  NOT NULL,
    result               VARCHAR(16)  NOT NULL,
    reviewer             VARCHAR(64)  NOT NULL,
    opinion              VARCHAR(1024),
    chunk_snapshot_count INT,
    reviewed_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    create_time          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_doc_review_document FOREIGN KEY (document_id) REFERENCES medical_document (id) ON DELETE CASCADE,
    CONSTRAINT ck_doc_review_action CHECK (action IN ('SUBMIT', 'APPROVE', 'REJECT')),
    CONSTRAINT ck_doc_review_result CHECK (result IN ('PENDING', 'APPROVED', 'REJECTED'))
);
COMMENT ON TABLE medical_document_review IS '文档审核记录（每次审核追加一行，不覆盖，支持专业审核追溯）';
COMMENT ON COLUMN medical_document_review.reviewer IS '审核人登录名，不存患者身份信息';
COMMENT ON COLUMN medical_document_review.chunk_snapshot_count IS '审核时切片数快照';
CREATE INDEX IF NOT EXISTS idx_doc_review_document ON medical_document_review (document_id, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_doc_review_reviewer ON medical_document_review (reviewer);

-- =============================================================
-- 9. update_time 自动维护（需求 5.4 要求 2，PostgreSQL 触发器）
-- =============================================================
CREATE OR REPLACE FUNCTION fn_set_update_time() RETURNS TRIGGER AS $$
BEGIN
    NEW.update_time := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
COMMENT ON FUNCTION fn_set_update_time() IS 'BEFORE UPDATE 时自动维护 update_time';

DROP TRIGGER IF EXISTS trg_sys_user_update_time ON sys_user;
CREATE TRIGGER trg_sys_user_update_time BEFORE UPDATE ON sys_user
    FOR EACH ROW EXECUTE FUNCTION fn_set_update_time();

DROP TRIGGER IF EXISTS trg_medical_document_update_time ON medical_document;
CREATE TRIGGER trg_medical_document_update_time BEFORE UPDATE ON medical_document
    FOR EACH ROW EXECUTE FUNCTION fn_set_update_time();

DROP TRIGGER IF EXISTS trg_medical_document_version_update_time ON medical_document_version;
CREATE TRIGGER trg_medical_document_version_update_time BEFORE UPDATE ON medical_document_version
    FOR EACH ROW EXECUTE FUNCTION fn_set_update_time();

DROP TRIGGER IF EXISTS trg_medical_chunk_update_time ON medical_chunk;
CREATE TRIGGER trg_medical_chunk_update_time BEFORE UPDATE ON medical_chunk
    FOR EACH ROW EXECUTE FUNCTION fn_set_update_time();

DROP TRIGGER IF EXISTS trg_medical_tag_update_time ON medical_tag;
CREATE TRIGGER trg_medical_tag_update_time BEFORE UPDATE ON medical_tag
    FOR EACH ROW EXECUTE FUNCTION fn_set_update_time();

DROP TRIGGER IF EXISTS trg_medical_document_file_update_time ON medical_document_file;
CREATE TRIGGER trg_medical_document_file_update_time BEFORE UPDATE ON medical_document_file
    FOR EACH ROW EXECUTE FUNCTION fn_set_update_time();

DROP TRIGGER IF EXISTS trg_medical_document_parse_task_update_time ON medical_document_parse_task;
CREATE TRIGGER trg_medical_document_parse_task_update_time BEFORE UPDATE ON medical_document_parse_task
    FOR EACH ROW EXECUTE FUNCTION fn_set_update_time();

-- =============================================================
-- 10. 检索白名单视图：严格保持第一阶段 15 列顺序与类型，尾部追加 9 列
--     过滤条件完全不变（需求 5.4 要求 4、5）
-- =============================================================
CREATE OR REPLACE VIEW v_rag_eligible_chunks AS
SELECT c.id            AS chunk_id,
       c.document_id,
       c.chunk_index,
       c.title         AS chunk_title,
       c.content,
       c.source_page,
       d.title         AS document_title,
       d.source,
       d.publisher,
       d.source_url,
       d.version,
       d.publish_date,
       d.effective_date,
       d.expire_date,
       d.category_id,
       c.token_count,
       c.overlap_token_count,
       c.section_path,
       c.context_meta,
       c.embedding_status,
       c.content_hash,
       d.chunk_count,
       d.review_status,
       d.status
FROM medical_chunk c
JOIN medical_document d ON d.id = c.document_id
WHERE c.status = 'ENABLED'
  AND d.review_status = 'APPROVED'
  AND d.status = 'PUBLISHED'
  AND (d.effective_date IS NULL OR d.effective_date <= CURRENT_DATE)
  AND (d.expire_date IS NULL OR d.expire_date >= CURRENT_DATE);
COMMENT ON VIEW v_rag_eligible_chunks IS 'RAG 检索白名单视图：过滤未审核、未发布、已过期与停用切片；V2 追加切片元数据与向量化状态列';

-- =============================================================
-- 11. 验收查询
-- =============================================================
-- 基表数应为 16：
-- SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE';
-- 视图列数应为 24（原 15 + 追加 9）：
-- SELECT count(*) FROM information_schema.columns WHERE table_name='v_rag_eligible_chunks';
-- 新增表与扩列：
-- SELECT column_name, data_type FROM information_schema.columns WHERE table_name='medical_document' AND column_name='parse_status';
-- SELECT table_name FROM information_schema.tables WHERE table_name LIKE 'medical_document_%' ORDER BY table_name;
