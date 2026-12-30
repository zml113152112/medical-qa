# 数据库设计（V1.0 · 第一阶段）

## 1. 总体约定

- 数据库：PostgreSQL 16，镜像 `pgvector/pgvector:pg16`，扩展 `vector`、`pg_trgm`。
- 主键策略：所有表主键 `BIGINT`，由应用层 MyBatis-Plus `ASSIGN_ID`（雪花 ID）生成，与 `mybatis-plus.global-config.db-config.id-type=assign_id` 一致；初始化种子数据使用显式 ID。
- 时间字段：业务表统一 `create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP`，需更新的表带 `update_time`。
- 状态枚举使用 `CHECK` 约束；外键在删除知识文档时级联删除切片/版本/标签关联，保证向量索引行同步清理。
- 升级脚本统一放 `sql/migration/`。
- 不存储姓名、身份证、病历等非必要患者身份信息；`sys_user.openid` 仅作微信小程序身份标识。

## 2. 表清单（13 张，与需求文档 5 章一致）

| 表名 | 说明 | 主要字段 |
|---|---|---|
| sys_user | 用户信息 | id, username, nickname, openid, role_id, status, create_time, update_time |
| sys_role | 角色信息 | id, role_code, role_name, description, create_time, update_time |
| medical_category | 医疗知识分类 | id, parent_id, category_code, category_name, category_type, sort_order, status |
| medical_document | 医疗知识文档 | 见 3.1 |
| medical_document_version | 文档版本 | id, document_id, version_no, content_snapshot, change_note, created_by |
| medical_chunk | 知识切片 | 见 3.2 |
| medical_tag | 医疗知识标签 | id, tag_name, tag_code, create_time |
| medical_document_tag | 文档标签关联 | id, document_id, tag_id（联合唯一） |
| qa_session | 问答会话 | id, user_id, title, status, create_time, update_time |
| qa_message | 问答消息 | 见 3.3 |
| qa_reference | 回答参考资料 | id, message_id, document_id, chunk_id, title, publisher, version, source_page, source_url |
| qa_feedback | 用户反馈 | id, message_id, session_id, user_id, rating, comment |
| sys_audit_log | 系统操作日志 | id, operator, operation, target_type, target_id, detail, ip |

> 需求文档 5 章列出的 13 张表已全部创建，另补充 `medical_document_version` 的版本快照字段与 `sys_role` 种子数据。视图 `v_rag_eligible_chunks` 为检索白名单，不计入基表。

## 3. 核心表字段

### 3.1 medical_document

| 字段 | 类型 | 约束 / 说明 |
|---|---|---|
| id | BIGINT | 主键（雪花 ID） |
| title | VARCHAR(512) | NOT NULL |
| category_id | BIGINT | FK → medical_category |
| source / publisher / source_url | VARCHAR | 来源追溯 |
| version | VARCHAR(32) | 默认 v1.0 |
| publish_date / effective_date / expire_date | DATE | 生效与失效时间；约束 expire_date >= effective_date |
| review_status | VARCHAR(32) | PENDING / APPROVED / REJECTED |
| status | VARCHAR(32) | DRAFT / PUBLISHED / OFFLINE |
| create_time / update_time | TIMESTAMP | 自动填充 |

### 3.2 medical_chunk

| 字段 | 类型 | 说明 |
|---|---|---|
| id / document_id | BIGINT | 主键 / FK（ON DELETE CASCADE） |
| chunk_index | INT | 与 document_id 联合唯一 |
| title / content | VARCHAR / TEXT | 切片标题与内容 |
| embedding | TEXT | 第一阶段占位；迁移脚本改为 `vector(1536)` |
| source_page | VARCHAR(64) | 原始页码/章节 |
| status | VARCHAR(16) | ENABLED / DISABLED |
| create_time / update_time | TIMESTAMP | 时间字段 |

### 3.3 qa_message

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT | 主键 |
| session_id | BIGINT | FK → qa_session（级联删除） |
| role | VARCHAR(16) | USER / ASSISTANT / SYSTEM |
| content | TEXT | 消息内容 |
| create_time | TIMESTAMP | 创建时间 |

## 4. 检索白名单视图（需求 5.4 要求 4、5）

```sql
CREATE OR REPLACE VIEW v_rag_eligible_chunks AS
SELECT ... FROM medical_chunk c JOIN medical_document d ON d.id = c.document_id
WHERE c.status = 'ENABLED'
  AND d.review_status = 'APPROVED'
  AND d.status = 'PUBLISHED'
  AND (d.effective_date IS NULL OR d.effective_date <= CURRENT_DATE)
  AND (d.expire_date IS NULL OR d.expire_date >= CURRENT_DATE);
```

- 只有审核通过且已发布的知识参与 RAG 检索；
- 过期知识自动从检索范围排除；
- 删除文档时 `medical_chunk` 外键级联删除，向量索引行同步清理；
- `MedicalChunkMapper.selectEligibleByKeyword` 通过该视图实现白名单检索示例。

## 5. 版本与审核设计

- `medical_document.version` 保存当前版本，`medical_document_version` 每次变更留存内容快照（document_id + version_no 唯一）。
- `review_status` 由审核接口流转：PENDING → APPROVED / REJECTED；`status` 由发布接口流转：DRAFT → PUBLISHED → OFFLINE。
- 审核与发布接口在第二阶段实现（第一阶段仅建表与约束）。

## 6. 索引

| 索引 | 用途 |
|---|---|
| idx_medical_document_category / review_status / expire | 分类、审核状态、过期过滤 |
| idx_medical_document_title_trgm | 标题模糊检索（pg_trgm GIN） |
| idx_medical_chunk_content_trgm | 全文检索辅助 |
| idx_medical_chunk_document / uq_medical_chunk | 切片定位与去重 |
| idx_qa_message_session / idx_qa_session_user | 会话历史查询 |
| idx_qa_reference_message / idx_qa_feedback_message | 引用与反馈查询 |

## 7. 迁移脚本

`sql/migration/V1__pgvector_embedding.sql`（第三阶段启用向量检索时执行）：

```sql
CREATE EXTENSION IF NOT EXISTS vector;
ALTER TABLE medical_chunk
    ALTER COLUMN embedding TYPE vector(1536) USING NULL::vector(1536);
CREATE INDEX idx_medical_chunk_embedding_hnsw
    ON medical_chunk USING hnsw (embedding vector_cosine_ops);
```

向量维度需根据最终选定的 Embedding 模型调整；真实数据需先完成向量化回填。

> 实际验证：PostgreSQL 16.16 + pgvector 0.8.7 下 V1 已执行成功（`vector(1536)` + HNSW 余弦索引），详见 [phase2-database-design.md](phase2-database-design.md) 第 7.2 节。该脚本为一次性脚本，重复执行会清空已有向量（`USING NULL::vector(1536)`），脚本头部已加警告注释。

## 8. 初始化数据

- `sys_role`：ADMIN、REVIEWER、USER 三个角色；
- `medical_category`：疾病百科（心血管/呼吸/消化/内分泌/神经/其他）、药品百科、检查检验百科、健康科普文章共 10 个分类，与需求 2.1 疾病分类一致。

## 9. 第二阶段扩展（设计已定稿，未实现代码）

完整设计见 [phase2-database-design.md](phase2-database-design.md)，接口契约见 [phase2-api-design.md](phase2-api-design.md)，可执行 DDL 为 `sql/migration/V2__phase2_knowledge_management.sql`。

- 基表由 13 张增至 16 张：新增 `medical_document_file`（原始文件元数据）、`medical_document_parse_task`（异步解析任务）、`medical_document_review`（审核记录）。
- 扩列 5 张表共 31 列：`sys_user`（2）、`medical_document`（17）、`medical_document_version`（4）、`medical_chunk`（7）、`medical_tag`（1）；第一阶段已有列的名称/类型/顺序均不变。
- 新增 15 个索引、5 个 CHECK 约束、7 个 `update_time` 自动维护触发器。
- `v_rag_eligible_chunks` 保持原 15 列顺序与过滤条件，仅在尾部追加 9 列（切片元数据与向量化状态），共 24 列。
- 迁移顺序：`init.sql` → `V2`（第二阶段）→ `V1`（第三阶段向量化，编号沿用历史命名，不代表阶段顺序）。

> 该迁移脚本为 PostgreSQL 专有语法，只在真实 PostgreSQL 执行；第一阶段 `mvn test` 的 H2 测试 profile 不受影响。
