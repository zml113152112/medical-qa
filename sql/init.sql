-- =============================================================
-- 医疗健康知识问答系统 - PostgreSQL 16 初始化脚本
-- 由 docker/docker-compose.yml 首次启动时自动执行
-- 与 application.yml、mybatis-plus.id-type=assign_id（BIGINT 雪花主键）保持一致
-- =============================================================

-- pgvector 扩展（验收标准 5：pgvector 扩展启用成功）
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- =============================================================
-- 1. 用户与角色
-- =============================================================
CREATE TABLE IF NOT EXISTS sys_role (
    id          BIGINT       PRIMARY KEY,
    role_code   VARCHAR(64)  NOT NULL UNIQUE,
    role_name   VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE sys_role IS '角色信息';
COMMENT ON COLUMN sys_role.id IS '统一主键策略：雪花 ID，由应用层生成';

CREATE TABLE IF NOT EXISTS sys_user (
    id          BIGINT       PRIMARY KEY,
    username    VARCHAR(64)  NOT NULL UNIQUE,
    nickname    VARCHAR(128),
    -- 仅保存微信 openid 作为身份标识，不采集姓名、身份证、病历等患者敏感信息
    openid      VARCHAR(128),
    role_id     BIGINT,
    status      VARCHAR(16)  NOT NULL DEFAULT 'ENABLED',
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_sys_user_role FOREIGN KEY (role_id) REFERENCES sys_role (id),
    CONSTRAINT ck_sys_user_status CHECK (status IN ('ENABLED', 'DISABLED'))
);
COMMENT ON TABLE sys_user IS '用户信息（不存储不必要的患者身份信息）';
CREATE INDEX IF NOT EXISTS idx_sys_user_openid ON sys_user (openid);

-- =============================================================
-- 2. 医疗知识分类 / 文档 / 版本 / 切片 / 标签
-- =============================================================
CREATE TABLE IF NOT EXISTS medical_category (
    id            BIGINT       PRIMARY KEY,
    parent_id     BIGINT       NOT NULL DEFAULT 0,
    category_code VARCHAR(64)  NOT NULL UNIQUE,
    category_name VARCHAR(128) NOT NULL,
    -- DISEASE 疾病 / DRUG 药品 / EXAMINATION 检查检验 / ARTICLE 科普文章
    category_type VARCHAR(32)  NOT NULL,
    sort_order    INT          NOT NULL DEFAULT 0,
    status        VARCHAR(16)  NOT NULL DEFAULT 'ENABLED',
    create_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_medical_category_type CHECK (category_type IN ('DISEASE', 'DRUG', 'EXAMINATION', 'ARTICLE', 'OTHER')),
    CONSTRAINT ck_medical_category_status CHECK (status IN ('ENABLED', 'DISABLED'))
);
COMMENT ON TABLE medical_category IS '医疗知识分类';

CREATE TABLE IF NOT EXISTS medical_document (
    id             BIGINT       PRIMARY KEY,
    title          VARCHAR(512) NOT NULL,
    category_id    BIGINT,
    source         VARCHAR(512),
    publisher      VARCHAR(256),
    source_url     VARCHAR(1024),
    version        VARCHAR(32)  NOT NULL DEFAULT 'v1.0',
    publish_date   DATE,
    effective_date DATE,
    expire_date    DATE,
    -- PENDING 待审 / APPROVED 审核通过 / REJECTED 审核驳回
    review_status  VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    -- DRAFT 草稿 / PUBLISHED 已发布 / OFFLINE 已下线
    status         VARCHAR(32)  NOT NULL DEFAULT 'DRAFT',
    create_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_medical_document_category FOREIGN KEY (category_id) REFERENCES medical_category (id),
    CONSTRAINT ck_medical_document_review CHECK (review_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_medical_document_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'OFFLINE')),
    CONSTRAINT ck_medical_document_date CHECK (expire_date IS NULL OR effective_date IS NULL OR expire_date >= effective_date)
);
COMMENT ON TABLE medical_document IS '医疗知识文档（支持审核、版本控制与来源追溯）';
CREATE INDEX IF NOT EXISTS idx_medical_document_category ON medical_document (category_id);
CREATE INDEX IF NOT EXISTS idx_medical_document_review_status ON medical_document (review_status, status);
CREATE INDEX IF NOT EXISTS idx_medical_document_expire ON medical_document (expire_date);
CREATE INDEX IF NOT EXISTS idx_medical_document_title_trgm ON medical_document USING gin (title gin_trgm_ops);

CREATE TABLE IF NOT EXISTS medical_document_version (
    id             BIGINT       PRIMARY KEY,
    document_id    BIGINT       NOT NULL,
    version_no     VARCHAR(32)  NOT NULL,
    title          VARCHAR(512) NOT NULL,
    content_snapshot TEXT,
    source         VARCHAR(512),
    publisher      VARCHAR(256),
    source_url     VARCHAR(1024),
    publish_date   DATE,
    effective_date DATE,
    expire_date    DATE,
    change_note    VARCHAR(1024),
    created_by     VARCHAR(64),
    create_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_doc_version_document FOREIGN KEY (document_id) REFERENCES medical_document (id) ON DELETE CASCADE,
    CONSTRAINT uq_doc_version UNIQUE (document_id, version_no)
);
COMMENT ON TABLE medical_document_version IS '文档版本（每次修改留存快照，支持版本回溯）';
CREATE INDEX IF NOT EXISTS idx_doc_version_document ON medical_document_version (document_id);

CREATE TABLE IF NOT EXISTS medical_chunk (
    id           BIGINT       PRIMARY KEY,
    document_id  BIGINT       NOT NULL,
    chunk_index  INT          NOT NULL,
    title        VARCHAR(512),
    content      TEXT         NOT NULL,
    -- 第一阶段预留：向量维度由后续 Embedding 模型确定，
    -- 见 sql/migration/V1__pgvector_embedding.sql 迁移为 vector(1536) 并建立索引
    embedding    TEXT,
    source_page  VARCHAR(64),
    status       VARCHAR(16)  NOT NULL DEFAULT 'ENABLED',
    create_time  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_medical_chunk_document FOREIGN KEY (document_id) REFERENCES medical_document (id) ON DELETE CASCADE,
    CONSTRAINT uq_medical_chunk UNIQUE (document_id, chunk_index),
    CONSTRAINT ck_medical_chunk_status CHECK (status IN ('ENABLED', 'DISABLED'))
);
COMMENT ON TABLE medical_chunk IS '知识切片（删除文档时级联删除，同步清理向量索引）';
COMMENT ON COLUMN medical_chunk.embedding IS '预留向量字段，第一阶段以 TEXT 存储占位，升级脚本改为 vector 类型';
CREATE INDEX IF NOT EXISTS idx_medical_chunk_document ON medical_chunk (document_id);
CREATE INDEX IF NOT EXISTS idx_medical_chunk_content_trgm ON medical_chunk USING gin (content gin_trgm_ops);

CREATE TABLE IF NOT EXISTS medical_tag (
    id          BIGINT      PRIMARY KEY,
    tag_name    VARCHAR(128) NOT NULL UNIQUE,
    tag_code    VARCHAR(128) NOT NULL UNIQUE,
    create_time TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE medical_tag IS '医疗知识标签';

CREATE TABLE IF NOT EXISTS medical_document_tag (
    id          BIGINT    PRIMARY KEY,
    document_id BIGINT    NOT NULL,
    tag_id      BIGINT    NOT NULL,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_doc_tag_document FOREIGN KEY (document_id) REFERENCES medical_document (id) ON DELETE CASCADE,
    CONSTRAINT fk_doc_tag_tag FOREIGN KEY (tag_id) REFERENCES medical_tag (id) ON DELETE CASCADE,
    CONSTRAINT uq_doc_tag UNIQUE (document_id, tag_id)
);
COMMENT ON TABLE medical_document_tag IS '文档标签关联';

-- =============================================================
-- 3. 问答会话 / 消息 / 参考资料 / 反馈
-- =============================================================
CREATE TABLE IF NOT EXISTS qa_session (
    id          BIGINT      PRIMARY KEY,
    user_id     BIGINT,
    title       VARCHAR(512),
    status      VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    create_time TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_qa_session_status CHECK (status IN ('ACTIVE', 'ARCHIVED', 'DELETED'))
);
COMMENT ON TABLE qa_session IS '问答会话';
CREATE INDEX IF NOT EXISTS idx_qa_session_user ON qa_session (user_id, create_time DESC);

CREATE TABLE IF NOT EXISTS qa_message (
    id          BIGINT      PRIMARY KEY,
    session_id  BIGINT      NOT NULL,
    -- USER 用户 / ASSISTANT AI / SYSTEM 系统
    role        VARCHAR(16) NOT NULL,
    content     TEXT        NOT NULL,
    create_time TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_qa_message_session FOREIGN KEY (session_id) REFERENCES qa_session (id) ON DELETE CASCADE,
    CONSTRAINT ck_qa_message_role CHECK (role IN ('USER', 'ASSISTANT', 'SYSTEM'))
);
COMMENT ON TABLE qa_message IS '问答消息';
CREATE INDEX IF NOT EXISTS idx_qa_message_session ON qa_message (session_id, create_time);

CREATE TABLE IF NOT EXISTS qa_reference (
    id          BIGINT       PRIMARY KEY,
    message_id  BIGINT       NOT NULL,
    document_id BIGINT,
    chunk_id    BIGINT,
    title       VARCHAR(512) NOT NULL,
    publisher   VARCHAR(256),
    version     VARCHAR(32),
    source_page VARCHAR(64),
    source_url  VARCHAR(1024),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_qa_reference_message FOREIGN KEY (message_id) REFERENCES qa_message (id) ON DELETE CASCADE
);
COMMENT ON TABLE qa_reference IS '回答参考资料（可追溯：名称、发布机构、版本、页码/章节）';
CREATE INDEX IF NOT EXISTS idx_qa_reference_message ON qa_reference (message_id);

CREATE TABLE IF NOT EXISTS qa_feedback (
    id          BIGINT      PRIMARY KEY,
    message_id  BIGINT,
    session_id  BIGINT,
    user_id     BIGINT,
    -- 1 满意 / 0 不满意；扩展可用 1~5 分
    rating      SMALLINT    NOT NULL,
    comment     VARCHAR(1024),
    create_time TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_qa_feedback_rating CHECK (rating BETWEEN 0 AND 5)
);
COMMENT ON TABLE qa_feedback IS '用户反馈';
CREATE INDEX IF NOT EXISTS idx_qa_feedback_message ON qa_feedback (message_id);

-- =============================================================
-- 4. 审计日志
-- =============================================================
CREATE TABLE IF NOT EXISTS sys_audit_log (
    id          BIGINT       PRIMARY KEY,
    operator    VARCHAR(64),
    operation   VARCHAR(64)  NOT NULL,
    target_type VARCHAR(64),
    target_id   VARCHAR(64),
    detail      TEXT,
    ip          VARCHAR(64),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE sys_audit_log IS '系统操作日志';
CREATE INDEX IF NOT EXISTS idx_audit_log_create_time ON sys_audit_log (create_time DESC);

-- =============================================================
-- 5. RAG 可检索知识视图
--    落实 5.4 要求：只有审核通过、已发布、未过期、切片启用的知识才能参与检索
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
       d.category_id
FROM medical_chunk c
JOIN medical_document d ON d.id = c.document_id
WHERE c.status = 'ENABLED'
  AND d.review_status = 'APPROVED'
  AND d.status = 'PUBLISHED'
  AND (d.effective_date IS NULL OR d.effective_date <= CURRENT_DATE)
  AND (d.expire_date IS NULL OR d.expire_date >= CURRENT_DATE);
COMMENT ON VIEW v_rag_eligible_chunks IS 'RAG 检索白名单视图：过滤未审核、未发布、已过期与停用切片';

-- =============================================================
-- 6. 初始化数据（角色、知识分类）
-- =============================================================
INSERT INTO sys_role (id, role_code, role_name, description) VALUES
    (1, 'ADMIN', '系统管理员', '管理后台与知识审核'),
    (2, 'REVIEWER', '医学审核员', '负责医学知识专业审核'),
    (3, 'USER', '小程序用户', '健康知识科普问答用户')
ON CONFLICT (id) DO NOTHING;

INSERT INTO medical_category (id, parent_id, category_code, category_name, category_type, sort_order) VALUES
    (100, 0, 'DISEASE', '疾病百科', 'DISEASE', 1),
    (101, 100, 'DISEASE_CARDIO', '心血管疾病', 'DISEASE', 1),
    (102, 100, 'DISEASE_RESPIRATORY', '呼吸系统疾病', 'DISEASE', 2),
    (103, 100, 'DISEASE_DIGESTIVE', '消化系统疾病', 'DISEASE', 3),
    (104, 100, 'DISEASE_ENDOCRINE', '内分泌疾病', 'DISEASE', 4),
    (105, 100, 'DISEASE_NEURO', '神经系统疾病', 'DISEASE', 5),
    (106, 100, 'DISEASE_OTHER', '其他常见疾病', 'DISEASE', 6),
    (200, 0, 'DRUG', '药品百科', 'DRUG', 2),
    (300, 0, 'EXAMINATION', '检查检验百科', 'EXAMINATION', 3),
    (400, 0, 'ARTICLE', '健康科普文章', 'ARTICLE', 4)
ON CONFLICT (id) DO NOTHING;

-- 校验信息：确认扩展与表数量
-- SELECT extname FROM pg_extension WHERE extname = 'vector';
-- SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE';
