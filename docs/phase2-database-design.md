# 第二阶段数据库设计（V2.0 · 知识库管理）

> 状态：**设计已定稿；16 张基表 + 检索白名单视图的实体/Mapper 映射已全部落地**（业务接口与知识库处理服务待实现）。DDL 已落地为可执行脚本 `sql/migration/V2__phase2_knowledge_management.sql`。
> 基线：第一阶段 [database-design.md](database-design.md)（13 张基表 + `v_rag_eligible_chunks` 视图 + 种子数据）。
> 配套：[phase2-api-design.md](phase2-api-design.md)。依据需求 5.4 数据库设计要求、第 8 章知识库建设要求、第 11 章第二阶段。

---

## 1. 设计目标与约束

| # | 需求 5.4 要求 | 第二阶段落实方式 |
|---|---|---|
| 1 | 所有主键采用统一策略 | 新增 3 张表仍用 `BIGINT` + 应用层 `ASSIGN_ID` 雪花 ID，不加序列/自增 |
| 2 | 业务表具备创建时间与必要的更新时间 | 新表均带 `create_time` / `update_time`；补 `medical_tag.update_time`；新增触发器自动维护 `update_time` |
| 3 | 知识文档必须支持版本管理 | `medical_document_version` 补 `file_hash` / `chunk_count` / `is_current` / `update_time`，部分唯一索引保证每文档唯一当前版本 |
| 4 | 只有审核通过且已发布的知识才能参与检索 | `v_rag_eligible_chunks` 原 15 列与过滤条件不变，V2 仅在末尾追加 9 列 |
| 5 | 知识过期后必须从检索范围排除 | 视图 `effective_date` / `expire_date` 条件不变 |
| 6 | 删除知识时同步处理对应向量索引 | 所有子表 `ON DELETE CASCADE`，切片行删除即清理其 `embedding` 向量；删除前置校验禁止删除已发布文档 |
| 7 | 不存储不必要的患者身份信息 | 审核/解析/审计表只存登录名、角色、IP、时间，不存姓名/身份证/病历 |
| 8 | 升级采用 migration 脚本管理 | `V2__phase2_knowledge_management.sql`，幂等 DDL，见第 7 节迁移顺序 |

**其他硬约束**：三态状态机（`parse_status` / `review_status` / `status`）用 `CHECK` 保证合法值；新表字段全部 `COMMENT`；不修改第一阶段已有列的类型、名称与顺序（保证已实现的实体/Mapper/XML 不受破坏）；与 `V1__pgvector_embedding.sql`（第三阶段把 `embedding` 改为 `vector(1536)`）不冲突——V2 完全不触碰 `embedding` 列本身，只新增 `embedding_status` / `indexed_time` / `content_hash`。

---

## 2. 表清单（13 → 16 张基表）

| 表名 | 状态 | 说明 |
|---|---|---|
| sys_role | 不变 | 角色（ADMIN / REVIEWER / USER 种子数据） |
| sys_user | **变更** | 新增 `password_hash`、`last_login_time`，支撑后台登录 |
| medical_category | 不变 | 分类树（`parent_id` + `category_type` + CHECK） |
| medical_document | **变更** | 新增 17 个字段（解析/审核/发布/审计/文件摘要） |
| medical_document_version | **变更** | 新增 4 个字段，快照完整化 |
| medical_chunk | **变更** | 新增 7 个字段（切片元数据与向量化状态） |
| medical_tag | **变更** | 新增 `update_time` |
| medical_document_tag | 不变 | 文档标签关联 |
| qa_session / qa_message / qa_reference / qa_feedback | 不变 | 问答侧表（第四阶段持久化时使用） |
| sys_audit_log | 不变 | 第二阶段开始写入 |
| **medical_document_file** | **新增** | 原始文件元数据（去重、存储、追溯） |
| **medical_document_parse_task** | **新增** | 异步解析任务（8 章流程状态与进度） |
| **medical_document_review** | **新增** | 审核记录（多次审核可追溯） |
| v_rag_eligible_chunks | **视图追加列** | 保持原 15 列顺序，尾部追加 9 列 |

---

## 3. 已有表字段变更

### 3.1 sys_user

| 新增字段 | 类型 | 说明 |
|---|---|---|
| password_hash | VARCHAR(256) | 加盐哈希（BCrypt），禁止明文；不进日志与审计 detail |
| last_login_time | TIMESTAMP | 最近登录时间 |

### 3.2 medical_document（新增 17 列）

| 新增字段 | 类型 | 默认 / 约束 | 说明 |
|---|---|---|---|
| parse_status | VARCHAR(16) | `'NONE'`，CHECK | `NONE / PENDING / PARSING / PARSED / FAILED` |
| chunk_count | INT | `0`，CHECK ≥ 0 | 当前切片数（解析完成后回填） |
| current_parse_task_id | BIGINT | 可空 | 当前解析任务，便于列表展示 |
| file_hash | VARCHAR(64) | 可空 | 当前文件 SHA-256 |
| file_type | VARCHAR(16) | 可空 | `PDF / DOC / DOCX / TXT / HTML / XLS / XLSX` |
| file_size | BIGINT | 可空 | 字节数 |
| review_by | VARCHAR(64) | 可空 | 最近审核人（登录名） |
| review_time | TIMESTAMP | 可空 | 最近审核时间 |
| review_opinion | VARCHAR(1024) | 可空 | 最近审核意见 |
| publish_by | VARCHAR(64) | 可空 | 发布人 |
| publish_time | TIMESTAMP | 可空 | 发布时间 |
| offline_by | VARCHAR(64) | 可空 | 下线人 |
| offline_time | TIMESTAMP | 可空 | 下线时间 |
| offline_reason | VARCHAR(1024) | 可空 | 下线原因 |
| created_by | VARCHAR(64) | 可空 | 创建人 |
| updated_by | VARCHAR(64) | 可空 | 最近修改人 |
| parse_error | VARCHAR(1024) | 可空 | 最近解析失败原因 |

> 设计取舍：`parse_status` / `chunk_count` / `file_*` 属于可从子表派生的冗余字段，用于文档分页列表避免 N+1 查询，由应用层在解析任务状态变更时同步维护；**真值以子表为准**，不建触发器自动推导。

### 3.3 medical_chunk（新增 7 列）

| 新增字段 | 类型 | 默认 / 约束 | 说明 |
|---|---|---|---|
| token_count | INT | CHECK 0~4096 | 切片 Token 数（需求 8 章 500~800） |
| overlap_token_count | INT | CHECK 0~1024 | 重叠长度（80~120） |
| section_path | VARCHAR(512) | 可空 | 章节路径，如「第 2 章 / 2.1 临床表现」 |
| context_meta | JSONB | 可空 | 适用范围 / 禁忌 / 证据等级 / 关键词 |
| content_hash | VARCHAR(64) | 可空 | 切片内容 SHA-256，用于增量向量化与变更检测 |
| embedding_status | VARCHAR(16) | `'NOT_INDEXED'`，CHECK | `NOT_INDEXED / INDEXED / FAILED`（第三阶段使用） |
| indexed_time | TIMESTAMP | 可空 | 向量化完成时间 |

`context_meta` 建议结构（保留适用范围、禁忌、证据等级等重要上下文，落实 8 章切片要求）：

```json
{
  "scope": "成人原发性高血压科普",
  "contraindication": "不适用于妊娠期高血压的个体化用药判断",
  "evidenceLevel": "指南共识",
  "keywords": ["高血压", "血压测量", "生活方式"]
}
```

> 切片编辑、重新切片、版本回滚后必须重算 `content_hash` 并把 `embedding_status` 重置为 `NOT_INDEXED`，避免第三阶段用到过期向量。

### 3.4 medical_document_version（新增 4 列）

| 新增字段 | 类型 | 说明 |
|---|---|---|
| file_hash | VARCHAR(64) | 该版本对应文件 SHA-256 |
| chunk_count | INT | 该版本切片数 |
| is_current | BOOLEAN | 是否当前版本；部分唯一索引 `uq_doc_version_current` 保证每文档仅一个 TRUE |
| update_time | TIMESTAMP | 更新时间（`is_current` 切换时由触发器维护） |

回滚不覆盖历史：用目标版本快照恢复内容并**生成新版本号**，把 `is_current` 迁移到新行，保留完整回溯链（接口设计 2.10）。

### 3.5 medical_tag

新增 `update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP`（满足 5.4 要求 2）。

---

## 4. 新增表结构

### 4.1 medical_document_file（原始文件元数据）

| 字段 | 类型 | 约束 / 说明 |
|---|---|---|
| id | BIGINT | 主键（ASSIGN_ID） |
| document_id | BIGINT | NOT NULL，FK → medical_document ON DELETE CASCADE |
| version_no | VARCHAR(32) | NOT NULL，对应版本号 |
| file_name | VARCHAR(512) | NOT NULL，原始文件名 |
| file_type | VARCHAR(16) | NOT NULL，CHECK 白名单 |
| mime_type | VARCHAR(128) | 可空 |
| file_size | BIGINT | NOT NULL，CHECK > 0 |
| file_hash | VARCHAR(64) | NOT NULL，SHA-256 |
| storage_type | VARCHAR(16) | `'LOCAL'`，CHECK（LOCAL / MINIO，预留 3.1 技术栈） |
| storage_path | VARCHAR(1024) | NOT NULL，本地相对路径或对象键 |
| parse_status | VARCHAR(16) | `'PENDING'`，CHECK |
| parse_error | VARCHAR(1024) | 可空 |
| uploaded_by | VARCHAR(64) | 可空 |
| create_time / update_time | TIMESTAMP | 自动填充 |

- `uq_doc_file (document_id, file_hash)`：同一文档不重复保存相同文件；跨文档重复由应用层按 `file_hash` 查询后返回 `3011`。
- 索引：`idx_doc_file_document`、`idx_doc_file_hash`、`idx_doc_file_parse_status`。

### 4.2 medical_document_parse_task（异步解析任务）

| 字段 | 类型 | 约束 / 说明 |
|---|---|---|
| id | BIGINT | 主键 |
| document_id | BIGINT | NOT NULL，FK CASCADE |
| file_id | BIGINT | NOT NULL，FK → medical_document_file ON DELETE CASCADE |
| status | VARCHAR(16) | `'PENDING'`，CHECK `PENDING / PARSING / PARSED / FAILED` |
| stage | VARCHAR(32) | 8 章流程：`UPLOADED / TYPE_CHECK / PARSE / CLEAN / EXTRACT / CHUNK / DONE` |
| progress | SMALLINT | 0~100，CHECK |
| retry_count | SMALLINT | 默认 0 |
| max_retry | SMALLINT | 默认 3 |
| chunk_count | INT | 默认 0 |
| token_total | INT | 默认 0 |
| error_message | VARCHAR(1024) | 可空，不暴露堆栈 |
| start_time / finish_time | TIMESTAMP | 可空 |
| create_time / update_time | TIMESTAMP | 自动填充 |

- 索引：`idx_parse_task_document`、`idx_parse_task_status (status, create_time DESC)`。
- 与 `medical_document.current_parse_task_id` 对应；任务终态同步回写文档的 `parse_status` / `chunk_count` / `parse_error`。

### 4.3 medical_document_review（审核记录）

| 字段 | 类型 | 约束 / 说明 |
|---|---|---|
| id | BIGINT | 主键 |
| document_id | BIGINT | NOT NULL，FK CASCADE |
| version_no | VARCHAR(32) | NOT NULL，审核针对的版本 |
| action | VARCHAR(32) | `SUBMIT / APPROVE / REJECT`（CHECK） |
| result | VARCHAR(16) | `PENDING / APPROVED / REJECTED`（CHECK） |
| reviewer | VARCHAR(64) | NOT NULL，登录名 |
| opinion | VARCHAR(1024) | 可空；REJECTED 时应用层强制非空 |
| chunk_snapshot_count | INT | 审核时切片数，便于追溯 |
| reviewed_at | TIMESTAMP | NOT NULL，默认当前时间 |
| create_time | TIMESTAMP | 自动填充 |

- 索引：`idx_doc_review_document (document_id, create_time DESC)`、`idx_doc_review_reviewer`。
- 每次审核追加一行，**不覆盖**；`medical_document.review_*` 保存最近一次结果（列表冗余）。

---

## 5. 索引、视图与数据库对象

### 5.1 新增索引清单

| 索引 | 表 / 表达式 | 用途 |
|---|---|---|
| idx_medical_document_create_time | medical_document (create_time DESC) | 列表按创建时间排序 |
| idx_medical_document_parse_status | medical_document (parse_status) | 解析中 / 失败筛选 |
| uq_doc_version_current | medical_document_version (document_id) WHERE is_current | 每文档唯一当前版本 |
| idx_doc_file_document / idx_doc_file_hash / idx_doc_file_parse_status | medical_document_file | 文档反查、去重、解析筛选 |
| idx_parse_task_document / idx_parse_task_status | medical_document_parse_task | 任务查询与轮询 |
| idx_doc_review_document / idx_doc_review_reviewer | medical_document_review | 审核追溯 |
| idx_medical_chunk_content_hash | medical_chunk (content_hash) | 增量向量化 |
| idx_medical_chunk_embedding_status | medical_chunk (embedding_status) | 第三阶段待向量化扫描 |
| idx_medical_chunk_context_meta | medical_chunk USING gin (context_meta jsonb_path_ops) | 证据等级/适用范围过滤 |
| idx_medical_chunk_section | medical_chunk (document_id, section_path) | 章节检索 |

**全文索引说明（需求 8 章最后一步）**：第一阶段已有 `idx_medical_chunk_content_trgm`（`pg_trgm` GIN），第二阶段中文子串检索继续用它；PostgreSQL 内置 `simple` 配置对中文分词效果有限，若需要真正的中文全文检索，按需求 11 章第三阶段「Elasticsearch 全文检索（按实际需求决定）」接入，不在 V2 建 `tsvector` 索引，避免引入无效对象。`V2` 脚本中给出可选注释版 DDL。

### 5.2 检索白名单视图（严格追加列）

`CREATE OR REPLACE VIEW` 保持原有 15 列**顺序与类型不变**（PostgreSQL 只允许尾部追加列），尾部追加：

`token_count`、`overlap_token_count`、`section_path`、`context_meta`、`embedding_status`、`content_hash`、`chunk_count`、`review_status`、`status`。

视图过滤条件**完全不变**（落实 5.4 要求 4、5）：

```sql
WHERE c.status = 'ENABLED'
  AND d.review_status = 'APPROVED'
  AND d.status = 'PUBLISHED'
  AND (d.effective_date IS NULL OR d.effective_date <= CURRENT_DATE)
  AND (d.expire_date IS NULL OR d.expire_date >= CURRENT_DATE);
```

> 第二阶段发布后，第三阶段 RAG 检索与 C 端公开接口直接受益于追加的 `section_path` / `context_meta` / `embedding_status` 列，无需再改视图。

### 5.3 update_time 自动维护触发器

新增通用函数 `fn_set_update_time()`，在 `sys_user`、`medical_document`、`medical_document_version`、`medical_chunk`、`medical_tag`、`medical_document_file`、`medical_document_parse_task` 上建 `BEFORE UPDATE` 触发器，保证 5.4 要求 2 不依赖应用层自觉。使用 `CREATE OR REPLACE FUNCTION` + `DROP TRIGGER IF EXISTS` 保证幂等。

> 该语法为 PostgreSQL 专有；V2 只在真实 PostgreSQL 执行，第一阶段 `mvn test` 使用的 H2 测试 profile（`application-test.yml`）不执行迁移脚本，不受影响。

---

## 6. 状态机与数据一致性

### 6.1 三态流转（与接口设计 3.1 一致）

| 组 | 取值 | 落库列 | 驱动方 |
|---|---|---|---|
| 解析 | `NONE → PENDING → PARSING → PARSED / FAILED` | `medical_document.parse_status`、`medical_document_file.parse_status`、`medical_document_parse_task.status` | 异步解析任务 |
| 审核 | `PENDING → APPROVED / REJECTED`（修改/替换文件/回滚重置为 PENDING） | `medical_document.review_status`、`medical_document_review.result` | 审核接口 |
| 发布 | `DRAFT → PUBLISHED → OFFLINE → PUBLISHED` | `medical_document.status` | 发布 / 下线接口 |

### 6.2 一致性规则（应用层事务边界，DDL 无法表达）

1. 上传：文档 + 文件 + v1.0 版本（`is_current=TRUE`）+ 标签关联 + 解析任务 + 审计日志，**单事务**。
2. 解析完成：写切片 + 回填 `chunk_count` / `token_total` / `parse_status` / `current_parse_task_id`，**单事务**；失败写 `error_message` 并置 `FAILED`。
3. 修改 / 替换文件 / 版本回滚：旧版本 `is_current=FALSE` → 新版本 `is_current=TRUE` → `review_status=PENDING` → 旧切片删除 → 重新切片，**单事务**；已发布状态禁止执行。
4. 审核 / 发布 / 下线：文档状态 + 审核记录/发布字段 + 审计日志，**单事务**。
5. 删除：仅允许非 `PUBLISHED`；依赖 `ON DELETE CASCADE` 原子清理文件、任务、切片（含 `embedding` 向量行）、版本、标签、审核记录。

### 6.3 删除与向量索引（5.4 要求 6）

- 第二阶段：`embedding` 仍为 `TEXT` 占位，删除切片行即删除向量数据。
- 第三阶段执行 `V1__pgvector_embedding.sql` 后：`embedding` 为 `vector(1536)` 且建有 HNSW 索引，切片行删除由 PostgreSQL 自动同步索引，无需额外清理任务。
- 若后续引入独立外部向量库，需在删除事务中记录 `chunk_id` 集合并异步清理；本设计不引入外部索引。

---

## 7. 迁移脚本与执行顺序

| 顺序 | 脚本 | 阶段 | 内容 |
|---|---|---|---|
| 0 | `sql/init.sql` | 第一阶段 | 13 张基表、视图、扩展、种子数据（容器首次启动自动挂载） |
| 1 | `sql/migration/V2__phase2_knowledge_management.sql` | **第二阶段** | 3 张新表、5 张表扩列、索引、触发器、视图追加列、注释 |
| 2 | `sql/migration/V1__pgvector_embedding.sql` | 第三阶段 | `embedding: TEXT → vector(1536)` + HNSW 索引 |

> **编号说明**：`V1` 为第一阶段交付时预留的「第三阶段向量化脚本」，编号沿用历史命名，**不代表阶段顺序**。实际按上表顺序执行；V2 与 V1 互不依赖、互不冲突（V2 不改 `embedding` 列）。

执行方式（Docker Compose 启动后）：

```bash
docker exec -it medical-qa-postgres psql -U medical_qa -d medical_qa \
  -f /docker-entrypoint-initdb.d/../migration/V2__phase2_knowledge_management.sql
# 或宿主执行：
psql -h localhost -U medical_qa -d medical_qa -f sql/migration/V2__phase2_knowledge_management.sql
```

脚本幂等：全部使用 `ADD COLUMN IF NOT EXISTS` / `CREATE TABLE IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS` / `CREATE OR REPLACE VIEW` / `DROP TRIGGER IF EXISTS`，可重复执行。

验收 SQL：

```sql
-- 基表数应为 16
SELECT count(*) FROM information_schema.tables
WHERE table_schema='public' AND table_type='BASE TABLE';

-- 新表与扩列
SELECT column_name, data_type FROM information_schema.columns
WHERE table_name='medical_document' AND column_name='parse_status';
SELECT count(*) FROM medical_document_review;

-- 视图列数应为 24（原 15 + 追加 9）
SELECT count(*) FROM information_schema.columns WHERE table_name='v_rag_eligible_chunks';
```

### 7.1 实际执行验证（PostgreSQL 16.16，全部 PASS）

本机无 Docker / psql，采用**便携版 PostgreSQL 16.16 二进制**（`io.zonky.test:embedded-postgres-binaries-windows-amd64:16.16.0`，含 pg_trgm，不含 pgvector DLL）+ Node `pg` 客户端，在 `127.0.0.1:55432` 临时实例上验证：

| 步骤 | 结果 |
|---|---|
| 干净库执行 `sql/init.sql`（仅注释 `CREATE EXTENSION vector`，因无 pgvector DLL；V2 不触碰 `embedding` 列，基线等价） | OK，13 张基表 |
| **原封不动**执行 `V2__phase2_knowledge_management.sql` | **OK，无任何错误** |
| 结构验收：16 张基表、3 张新表、31 列扩列（`context_meta` 为 JSONB）、视图 24 列、部分唯一索引、GIN 索引、7 个触发器、CHECK 约束、触发器函数 | 全部 PASS |
| 视图 WHERE 条件（取自 `pg_get_viewdef`） | `c.status='ENABLED' AND d.review_status='APPROVED' AND d.status='PUBLISHED' AND (effective_date …) AND (expire_date …)`，与第一阶段一致 |
| 数据级验收：发布前白名单 0 行 → 发布后 1 行且追加列有值 → 过期后 0 行 | PASS |
| `update_time` 触发器生效；非法 `parse_status` / `token_count` 被 CHECK 拒绝；第二行 `is_current=TRUE` 被部分唯一索引拒绝 | PASS |
| 删除文档，5 张子表（含切片/向量行）级联清零 | PASS |
| **二次执行 V2 验证幂等** | OK，仍为 16 张表 / 24 列 |

**执行注意事项（真实发现）**：`init.sql` 中的 `CREATE OR REPLACE VIEW` 只有 15 列，若**已执行 V2 之后**重复挂载 `init.sql`（例如重建容器但复用旧数据卷），PostgreSQL 会报 `cannot drop columns from view`。正常顺序 `init.sql → V2` 不受影响；如需重置，先 `DROP VIEW v_rag_eligible_chunks` 或重建数据库。

### 7.2 pgvector 与 V1 实际执行验证（PostgreSQL 16.16 + pgvector 0.8.7，全部 PASS）

后续补装了 **pgvector 0.8.7 Windows 预编译包**（`1Henryc/pgvector-windows-binaries` 的 `pgvector-v0.8.7-pg16-windows-x64.zip`，SHA-256 与官方 `SHA256SUMS.txt` 一致）：`vector.dll` 放入便携 PG 的 `lib/`（并复制到 `bin/` 兜底），`vector--0.8.7.sql` 等扩展脚本放入 `share/extension/`，重启服务后执行：

| 步骤 | 结果 |
|---|---|
| `CREATE EXTENSION vector` | OK，`pg_extension` = `vector 0.8.7`；`SELECT '[1,2,3]'::vector` 正常 |
| **原封不动**执行 `V1__pgvector_embedding.sql` | **OK，无任何错误** |
| `embedding` 列类型 → `vector(1536)`；`idx_medical_chunk_embedding_hnsw` 为 HNSW + `vector_cosine_ops` | PASS |
| V1 后 V2 的 16 张表 / 24 列视图仍完好且可查询；**再次执行 V2** 无冲突、`embedding` 未被还原为 TEXT | PASS |
| 写入真实 1536 维向量 → 余弦距离 `<=>` 查询（相似度 1）→ 已发布切片进入白名单视图且携带 V2 追加列 | PASS |
| 删除文档后向量行级联清零（落实 5.4 要求 6，HNSW 索引同步） | PASS |

**真实发现（已在 V1 脚本头部加警告注释）**：V1 的 `ALTER COLUMN ... USING NULL::vector(1536)` 是**无条件全表重写**，DDL 可重复执行，但**二次执行会把已有 embedding 全部置 NULL**，需重新回填。它是第三阶段的一次性脚本，只应执行一次；生产环境应加条件判断或先备份。

> 完整迁移链 `init.sql → V2 → V1` 已在真实 PostgreSQL 16.16 上端到端验证通过；Docker Compose 的 `pgvector/pgvector:pg16` 镜像已内置扩展，生产环境无需手动安装 DLL。

---

## 8. ER 关系

```mermaid
erDiagram
    sys_role ||--o{ sys_user : "role_id"
    medical_category ||--o{ medical_document : "category_id"
    medical_document ||--o{ medical_document_file : "CASCADE"
    medical_document ||--o{ medical_document_parse_task : "CASCADE"
    medical_document ||--o{ medical_document_review : "CASCADE"
    medical_document ||--o{ medical_document_version : "CASCADE"
    medical_document ||--o{ medical_chunk : "CASCADE"
    medical_document ||--o{ medical_document_tag : "CASCADE"
    medical_tag ||--o{ medical_document_tag : "CASCADE"
    medical_document_file ||--o{ medical_document_parse_task : "file_id CASCADE"
    medical_document ||--o| medical_document_parse_task : "current_parse_task_id"
    qa_session ||--o{ qa_message : "CASCADE"
    qa_message ||--o{ qa_reference : "CASCADE"

    medical_document {
        BIGINT id PK
        VARCHAR review_status "PENDING/APPROVED/REJECTED"
        VARCHAR status "DRAFT/PUBLISHED/OFFLINE"
        VARCHAR parse_status "NONE~FAILED (V2)"
        INT chunk_count "V2"
        DATE effective_date
        DATE expire_date
    }
    medical_chunk {
        BIGINT id PK
        BIGINT document_id FK
        TEXT embedding "TEXT→vector(1536) in V1"
        VARCHAR embedding_status "V2"
        JSONB context_meta "V2"
        VARCHAR section_path "V2"
    }
    medical_document_parse_task {
        BIGINT id PK
        VARCHAR status
        VARCHAR stage
        SMALLINT progress
    }
```

---

## 9. 工程落地（数据表映射已完成，业务接口待实现）

### 9.1 实体与 Mapper（各 17 个：16 张基表 + 1 个视图）

第一阶段已有 8 个实体/Mapper，本次补齐 8 张缺失表并新增检索白名单视图的只读映射，字段严格按 `init.sql` + V2 脚本，保持手写 getter/setter 风格：

| 新增实体 / Mapper | 对应表 / 视图 | 列数 |
|---|---|---|
| `SysRole` / `SysRoleMapper` | sys_role | 6 |
| `SysUser` / `SysUserMapper` | sys_user（含 V2 的 2 列） | 10 |
| `SysAuditLog` / `SysAuditLogMapper` | sys_audit_log | 8 |
| `MedicalTag` / `MedicalTagMapper` | medical_tag（含 V2 的 1 列） | 5 |
| `MedicalDocumentTag` / `MedicalDocumentTagMapper` | medical_document_tag | 4 |
| `MedicalDocumentFile` / `MedicalDocumentFileMapper` | medical_document_file | 15 |
| `MedicalDocumentParseTask` / `MedicalDocumentParseTaskMapper` | medical_document_parse_task | 15 |
| `MedicalDocumentReview` / `MedicalDocumentReviewMapper` | medical_document_review | 10 |
| `RagEligibleChunk` / `RagEligibleChunkMapper` | v_rag_eligible_chunks（只读视图） | 24 |

**修改已有实体**：`MedicalDocument`（+17 → 31 列）、`MedicalChunk`（+7 → 17 列）、`MedicalDocumentVersion`（+4 → 18 列）；`MedicalCategory`、`QaSession`、`QaMessage`、`QaReference`、`QaFeedback` 不变。

**补充的基础设施**：
- `com.medical.common.JsonbStringTypeHandler`：JSONB 列用 `setObject(index, value, Types.OTHER)` 写入，避免 PostgreSQL 报 `column is of type jsonb but expression is of type character varying`；不依赖编译期不可见的 `PGobject`（postgresql 依赖为 runtime scope），也无需改 JDBC URL。
- `MedicalChunk` / `RagEligibleChunk` 开启 `@TableName(autoResultMap = true)`，`contextMeta` 标注 `@TableField(typeHandler = JsonbStringTypeHandler.class)`，保证查询映射。
- `com.medical.config.MybatisPlusConfig`：`MybatisPlusInterceptor` + `PaginationInnerInterceptor(DbType.POSTGRE_SQL)`，支撑接口设计 0.2 的统一分页结构。
- `RagEligibleChunkMapper`：视图只读关键词检索，供 C 端公开接口与第三阶段 RAG 使用。
- pom 新增 `com.baomidou:mybatis-plus-jsqlparser:3.5.12`（MyBatis-Plus 3.5.9 起把分页插件拆到独立模块，缺失会编译报「找不到 PaginationInnerInterceptor」）。

### 9.2 验证结果（真实执行）

- `mvn clean test`：**BUILD SUCCESS**，137 个主源码 + 11 个测试类，`Tests run: 36, Failures: 0, Errors: 0, Skipped: 4`（4 个为需 Docker 的集成测试）。Spring 上下文测试通过，说明新增 17 个 Mapper、分页插件与全部第二阶段 Bean 在 H2 测试 profile 下可正常加载。
- 新增 `TableMappingTest`（6 项）与 `Phase2ContractTest`（3 项）：16 张基表 `@TableName` 集合、视图 24 列、17 个 Mapper 继承 `BaseMapper`、V2 扩列字段、JSONB TypeHandler、分页插件配置、38 个端点与错误码/权限注解核对。
- 在已执行 `init.sql → V2 → V1` 的便携 PostgreSQL 16.16 上做**实体字段 ↔ 数据库列**逐表核对：17 个实体共 200 个字段全部命中真实列，实体与 Mapper 一一对应，**52 项检查 `ALL PASS`**，无漏列、无错名。
- 接口层端到端验证：真实 jar 连该库跑 **50 项 curl 全链路验证 `ALL PASS`**（上传→解析→切片→审核→发布→C 端可见→下线→删除，含 3006/3007/3009/3014/3011 错误码），详见 `phase2-api-design.md` 第 8 节。

### 9.3 已落地与后续

- **已落地**：pom 补齐 `pdfbox:3.0.3`、`poi:5.3.0` + `poi-ooxml` + `poi-scratchpad`（旧版 DOC/HWPF）、`jsoup:1.20.1`；`knowledge/` 目录已填充 `KnowledgeFileService`（校验/存储/正文抽取）与 `DocumentParseService`（异步解析、清洗、章节提取、切片）。
- **已落地**：`AuthInterceptor` + `@RequireRole` token 鉴权（不引入 Spring Security 框架）、BCrypt 加盐哈希、本地 `LOCAL` 文件存储（预留 `MINIO`）、34 个知识接口 + 3 个认证接口的 Controller/Service/DTO/VO。
- **后续**：Vue3 管理后台页面（`medical-qa-admin/`）、第三阶段真实 RAG 检索与向量化回填、第四阶段会话/反馈持久化；如需集群部署，把内存 token 换成 JWT / Redis 会话。
- 第一阶段 13 张表的列名、类型、约束、种子数据、视图过滤条件**全部不变**，7.1 / 7.2 接口行为不变（`mvn clean test` 仍走 H2 测试 profile，不执行 V2）；第三/四阶段只需读取视图追加列与 `embedding_status`，无需再改表结构。
