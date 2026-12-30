# 第二阶段接口设计（V2.0 · 知识库管理）

> 注：本文为第二阶段历史设计契约（端口示例已同步为现网网关 8088）；现网已演进为 Docker 微服务（admin/mini/knowledge + ES），部署与验收见根目录 `README.md`。
> 状态：**Controller / Service 已按本契约实现并真实跑通**（38 个端点、50 项接口验证全部 PASS），见第 8 节。本文是第二阶段的开发契约，不改动第一阶段已实现的 7.1 / 7.2 接口。
> 依据：需求规格说明书 V1.0 第 7.3 节、第 8 章、第 9 章、第 11 章（第二阶段）、第 5.4 节数据库设计要求。
> 配套文档：[phase2-database-design.md](phase2-database-design.md)、迁移脚本 `sql/migration/V2__phase2_knowledge_management.sql`。

---

## 0. 设计约定

### 0.1 通用规则

| 项 | 约定 |
|---|---|
| 统一前缀 | `/api/v1`（沿用第一阶段） |
| 统一响应 | `{ "code": 200, "message": "success", "data": {}, "timestamp": 1734940800000 }` |
| 认证 | 管理后台接口除 `/auth/login` 外均需 `Authorization: Bearer <token>`；C 端公开只读接口免认证 |
| ID 传输 | 所有 `BIGINT` 雪花 ID **在 JSON 中以 string 传输**（避免 JS 精度丢失），与第一阶段 `sessionId` 一致 |
| 时间格式 | `yyyy-MM-dd HH:mm:ss`（请求/响应），日期 `yyyy-MM-dd`；时区 GMT+8，与 `application.yml` 一致 |
| 参数校验 | Jakarta Validation；失败返回 `code=1001` |
| 分页 | 统一 `pageNum`（默认 1）、`pageSize`（默认 20，最大 100） |
| 审计 | 所有写操作（增删改、审核、发布、下线、回滚）写 `sys_audit_log`，记录 operator / operation / target_type / target_id / detail / ip |

### 0.2 统一分页结构

```json
{
  "code": 200,
  "message": "success",
  "data": {
    "records": [],
    "total": 128,
    "pageNum": 1,
    "pageSize": 20,
    "pages": 7
  },
  "timestamp": 1734940800000
}
```

### 0.3 错误码扩充（在 ResultCode 第一阶段基础上新增）

| code | 含义 | 典型场景 |
|---|---|---|
| 3001 | 不支持的文件类型 | 上传 `.exe`、非白名单后缀 |
| 3002 | 文件超过大小限制 | 超过 `medical.knowledge.upload.max-file-size`（默认 50MB） |
| 3003 | 知识文档不存在 | GET/PUT/DELETE 传入无效 id |
| 3004 | 文档解析失败 | 解析任务终态 FAILED，或解析结果为空 |
| 3005 | 非法状态流转 | 未审核通过就发布、草稿直接下线等 |
| 3006 | 审核未通过，禁止发布 | `review_status != APPROVED` |
| 3007 | 已发布文档禁止删除/修改 | 需先调用下线接口 |
| 3008 | 版本不存在或回滚失败 | 版本号无效、版本内容缺失 |
| 3009 | 切片参数非法 | token 范围或重叠长度不符合 8 章要求 |
| 3010 | 分类存在子分类或已关联文档 | 禁止删除 |
| 3011 | 文件重复 | 同 `file_hash` 已存在 |
| 3012 | 解析任务不存在 | 任务 id 无效 |
| 3013 | 切片不存在 | chunk id 无效 |
| 3014 | 标签已被引用 | 禁止删除 |
| 4010 | 文件存储不可用 | 本地磁盘/MinIO 写入失败 |

> 沿用第一阶段既有码：200 / 400 / 401 / 403 / 404 / 405 / 500、1001 参数校验失败、1002 业务处理失败、2001 安全拒答、2002 资料不足、4004 会话不存在、5001 模型供应商不可用。

### 0.4 权限矩阵

| 接口组 | ADMIN | REVIEWER | USER（小程序） |
|---|---|---|---|
| 认证 `/auth/*` | ✅ | ✅ | — |
| 分类 `/knowledge/category/*` 写操作 | ✅ | ❌ | ❌ |
| 文档上传/修改/删除/发布/下线/回滚 | ✅ | ❌ | ❌ |
| 审核 `/review`、待审列表、审核记录 | ✅ | ✅ | ❌ |
| 切片重建/编辑/启停 | ✅ | ❌ | ❌ |
| 文档/切片/版本/解析任务查询 | ✅ | ✅ | ❌ |
| 标签管理 | ✅ | ❌ | ❌ |
| 审计日志、统计看板 | ✅ | ❌ | ❌ |
| C 端公开只读 `/knowledge/public/*` | 免认证 | 免认证 | ✅ |

> 角色取自 `sys_role` 种子数据（ADMIN / REVIEWER / USER）。鉴权失败返回 401（未登录）/ 403（无权限）。

---

## 1. 认证接口（补充设计）

需求文档未定义后台登录方式，但管理后台与 `sys_user`/`sys_role` 已存在，故补充最小认证契约。第一阶段不实现，不改动 `/api/v1/system/*` 与 `/api/v1/ai/*`。

| 请求方式 | 接口 | 说明 |
|---|---|---|
| POST | `/auth/login` | 用户名密码登录，返回 token |
| POST | `/auth/logout` | 退出登录 |
| GET | `/auth/current` | 当前登录用户信息与角色权限 |

`POST /api/v1/auth/login` 请求：

```json
{ "username": "admin", "password": "******" }
```

响应 `data`：`token`、`tokenType`（`Bearer`）、`expiresIn`（秒）、`user`（`id`、`username`、`nickname`、`roleCode`、`roleName`）。

> 密码须加盐哈希存储（`sys_user` 第二阶段新增 `password_hash` 字段，见数据库设计 3.1）；禁止明文、禁止写入日志与审计 `detail`。

---

## 2. 知识管理接口（需求 7.3 落地）

### 2.1 接口总览

| # | 请求方式 | 接口 | 说明 | 来源 |
|---|---|---|---|---|
| 1 | POST | `/knowledge/document/upload` | 上传文档（multipart） | 7.3 |
| 2 | GET | `/knowledge/document/page` | 文档分页 | 7.3 |
| 3 | GET | `/knowledge/document/{id}` | 文档详情 | 7.3 |
| 4 | PUT | `/knowledge/document/{id}` | 修改文档 | 7.3 |
| 5 | DELETE | `/knowledge/document/{id}` | 删除文档 | 7.3 |
| 6 | POST | `/knowledge/document/{id}/review` | 审核文档 | 7.3 |
| 7 | POST | `/knowledge/document/{id}/publish` | 发布文档 | 7.3 |
| 8 | POST | `/knowledge/document/{id}/offline` | 下线文档 | 补充（status 需可回到 OFFLINE） |
| 9 | POST | `/knowledge/document/{id}/file` | 替换文件（触发新版本与重新解析） | 补充（版本管理） |
| 10 | GET | `/knowledge/document/{id}/versions` | 版本列表 | 补充（版本管理） |
| 11 | POST | `/knowledge/document/{id}/version/{versionNo}/rollback` | 版本回滚 | 补充（版本管理） |
| 12 | GET | `/knowledge/document/{id}/chunks` | 切片分页 | 补充（知识切片） |
| 13 | POST | `/knowledge/document/{id}/chunk/rebuild` | 重新切片 | 补充（知识切片） |
| 14 | PUT | `/knowledge/chunk/{id}` | 编辑切片 | 补充（知识切片） |
| 15 | PUT | `/knowledge/chunk/{id}/status` | 启用/停用切片 | 补充（知识切片） |
| 16 | GET | `/knowledge/parse/task/{id}` | 解析任务状态 | 补充（8 章流程） |
| 17 | GET | `/knowledge/parse/tasks` | 解析任务列表 | 补充 |
| 18 | POST | `/knowledge/parse/task/{id}/retry` | 重试解析任务 | 补充 |
| 19 | GET | `/knowledge/review/todo` | 待审文档列表 | 补充（专业审核） |
| 20 | GET | `/knowledge/document/{id}/reviews` | 审核记录 | 补充（审核追溯） |
| 21 | GET | `/knowledge/category/tree` | 分类树 | 补充（分类管理） |
| 22 | POST | `/knowledge/category` | 新增分类 | 补充 |
| 23 | PUT | `/knowledge/category/{id}` | 修改分类 | 补充 |
| 24 | DELETE | `/knowledge/category/{id}` | 删除分类 | 补充 |
| 25 | PUT | `/knowledge/category/{id}/status` | 启用/停用分类 | 补充 |
| 26 | GET | `/knowledge/tag` | 标签列表 | 补充 |
| 27 | POST | `/knowledge/tag` | 新增标签 | 补充 |
| 28 | PUT / DELETE | `/knowledge/tag/{id}` | 修改 / 删除标签 | 补充 |
| 29 | PUT | `/knowledge/document/{id}/tags` | 设置文档标签 | 补充 |
| 30 | GET | `/knowledge/dashboard/overview` | 知识库统计看板 | 补充 |
| 31 | GET | `/knowledge/audit-log/page` | 审计日志分页 | 补充 |
| 32 | GET | `/knowledge/public/categories` | C 端分类（只读） | 补充（小程序百科数据源） |
| 33 | GET | `/knowledge/public/document/{id}` | C 端文档详情（只读） | 补充 |
| 34 | GET | `/knowledge/public/search` | C 端知识搜索（只读） | 补充 |

### 2.2 POST `/knowledge/document/upload`

`Content-Type: multipart/form-data`，一次请求完成「创建文档 + 保存原文件 + 创建解析任务」。

| 表单字段 | 类型 | 校验 | 说明 |
|---|---|---|---|
| file | file | 必填 | PDF / DOC / DOCX / TXT / HTML / HTM / XLS / XLSX（8 章） |
| title | string | 必填，`@Size(max=512)` | 文档标题，缺省取文件名 |
| categoryId | string | 必填 | 分类 ID（雪花 ID 字符串） |
| source | string | 可选 | 文档来源 |
| publisher | string | 可选 | 发布机构 |
| sourceUrl | string | 可选 | 来源地址 |
| version | string | 可选，默认 `v1.0` | 版本号 |
| publishDate | date | 可选 | 发布日期 |
| effectiveDate | date | 可选 | 生效日期 |
| expireDate | date | 可选 | 失效日期，须 ≥ effectiveDate |
| tagIds | string | 可选 | 逗号分隔的标签 ID |
| changeNote | string | 可选 | 版本变更说明 |

服务端处理链（对应 8 章流程前 6 步）：

```text
文件类型与安全检查（后缀 + MIME + 魔数 + 大小 + SHA-256 去重）
   ↓
写入 medical_document（DRAFT / PENDING，parse_status=PENDING）
写入 medical_document_file（原始文件元数据，storage_type=LOCAL）
写入 medical_document_version（v1.0 快照）
写入 medical_document_tag
   ↓
创建异步解析任务 → 文档解析 → 内容清洗 → 结构化提取 → 知识切片
   ↓
parse_status=PARSED，chunk_count 回填，parse_task_id 返回给前端轮询
```

响应 `data`：

```json
{
  "documentId": "1954321000000000001",
  "fileId": "1954321000000000002",
  "parseTaskId": "1954321000000000003",
  "version": "v1.0",
  "parseStatus": "PENDING",
  "reviewStatus": "PENDING",
  "status": "DRAFT",
  "fileHash": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
}
```

> 上传成功即返回，不阻塞解析；前端用 `GET /knowledge/parse/task/{id}` 轮询直到 `PARSED / FAILED`。重复文件（`file_hash` 已存在）返回 `3011`。

### 2.3 GET `/knowledge/document/page`

查询参数：`pageNum`、`pageSize`、`title`（模糊）、`categoryId`、`categoryType`、`reviewStatus`、`status`、`parseStatus`、`tagId`、`source`、`publisher`、`expireSoon`（布尔，N 天内到期）、`createTimeStart` / `createTimeEnd`、`sortField`（默认 `create_time`）、`sortOrder`（`asc`/`desc`）。

`records[]` 元素：

| 字段 | 类型 | 说明 |
|---|---|---|
| id / title / categoryId / categoryName | string | 文档及分类 |
| source / publisher / sourceUrl / version | string | 来源追溯 |
| publishDate / effectiveDate / expireDate | date | 生效失效 |
| reviewStatus / status / parseStatus | string | 三组状态 |
| chunkCount / fileSize | int / long | 切片数、文件大小 |
| fileType / fileName | string | 原始文件 |
| createdBy / createTime / updateTime | string | 审计与时间 |
| reviewBy / reviewTime | string | 最近审核 |

### 2.4 GET `/knowledge/document/{id}`

返回 `data` = 2.3 全部字段 + `contentPreview`（解析后正文前 500 字）+ `tags[]` + `versions[]`（最近 5 个版本摘要）+ `chunkCount` + `parseError`。不存在返回 `3003`。

### 2.5 PUT `/knowledge/document/{id}`

请求体（仅允许修改元数据，**不允许**改文件内容、`review_status`、`status`、`version`）：

```json
{
  "title": "中国高血压防治指南（科普摘要）",
  "categoryId": "101",
  "source": "国家心血管病中心",
  "publisher": "国家心血管病中心",
  "sourceUrl": "https://example.org/guide",
  "publishDate": "2024-01-01",
  "effectiveDate": "2024-01-01",
  "expireDate": "2027-12-31",
  "tagIds": ["1", "2"],
  "changeNote": "补充禁忌说明"
}
```

**版本规则**：修改即生成新版本（`version` 按 `v1.0 → v1.1 → …` 递增），写 `medical_document_version` 快照并写审计日志。若 `status=PUBLISHED`，先自动下线（`OFFLINE`）并置 `review_status=PENDING`，禁止已发布内容被直接改写（需求 9「不允许未经审核的医学内容直接发布」）。已发布文档直接修改返回 `3007`（须显式调用 `/offline` 后再改）。

### 2.6 DELETE `/knowledge/document/{id}`

- 前置校验：`status=PUBLISHED` 返回 `3007`；`review_status=APPROVED` 且 `status=PUBLISHED` 必须先下线。
- 物理删除，`medical_document_file` / `medical_chunk` / `medical_document_version` / `medical_document_tag` / `medical_document_review` 由外键 `ON DELETE CASCADE` 一并删除，切片行删除即同步清理其 `embedding` 向量（落实 5.4 要求 6）。
- 若第三阶段已执行向量化，`DELETE` 前须记录待删除 chunk_id 集合供外部向量索引（若有）同步；本设计以库内 `vector` 列为准，无独立外部索引。
- 返回 `data=true`，写审计日志（`operation=DOCUMENT_DELETE`）。

### 2.7 POST `/knowledge/document/{id}/review`

```json
{
  "result": "APPROVED",
  "opinion": "内容与来源一致，符合科普要求",
  "versionNo": "v1.0"
}
```

| 字段 | 校验 | 说明 |
|---|---|---|
| result | 必填，`APPROVED` / `REJECTED` | 审核结论 |
| opinion | `REJECTED` 时必填，`@Size(max=1024)` | 审核意见 |
| versionNo | 可选，缺省取文档当前版本 | 审核针对的版本 |

- 前置：`parse_status=PARSED` 且 `chunk_count>0`，否则 `3004`。
- 写 `medical_document_review` 审核记录（多次审核可追溯）；更新 `medical_document.review_status` / `review_by` / `review_time` / `review_opinion`。
- `REJECTED` 时文档回到 `PENDING` 可修改后重新提交审核；`APPROVED` 后仅允许发布/下线，修改会重置为 `PENDING`。
- 响应 `data`：`documentId`、`versionNo`、`result`、`reviewBy`、`reviewTime`。

### 2.8 POST `/knowledge/document/{id}/publish`

```json
{ "effectiveDate": "2026-01-01", "expireDate": "2028-12-31" }
```

- 前置：`review_status=APPROVED`（否则 `3006`）、`status IN (DRAFT, OFFLINE)`（否则 `3005`）、`expire_date >= effective_date`、`chunk_count > 0`。
- 更新 `status=PUBLISHED`、`publish_time`、`publish_by`；切片 `status=ENABLED` 的行自此刻起进入 `v_rag_eligible_chunks` 白名单（5.4 要求 4、5）。
- 生效日期未到 / 已过期的知识由视图自动排除，无需定时任务。
- 响应 `data`：`documentId`、`status`、`publishTime`、`eligibleChunkCount`。

### 2.9 POST `/knowledge/document/{id}/offline`

- `status: PUBLISHED → OFFLINE`；下线后切片立即从检索白名单消失（视图按 `d.status='PUBLISHED'` 过滤）。
- 请求体可带 `reason`（下线原因，写审计日志）。已下线返回 `3005`。

### 2.10 文件替换与版本管理（9～11）

`POST /knowledge/document/{id}/file`（multipart：`file`、`changeNote`）

- 允许 `DRAFT` / `OFFLINE` 状态替换；`PUBLISHED` 返回 `3007`。
- 生成新版本号并写版本快照，旧文件与旧切片保留到新解析成功后原子替换：`medical_document_file` 新增一行，重新切片时先删该文档旧 `medical_chunk`（外键级联），再写入新切片并回填 `chunk_count`。
- `review_status` 重置为 `PENDING`，`parse_status=PENDING`，返回新的 `parseTaskId`。

`GET /knowledge/document/{id}/versions` → `data[]`：`versionNo`、`title`、`fileHash`、`chunkCount`、`changeNote`、`createdBy`、`createTime`、`isCurrent`。

`POST /knowledge/document/{id}/version/{versionNo}/rollback`

```json
{ "changeNote": "回退到上一稳定版本" }
```

- 前置：版本存在（否则 `3008`）、文档非 `PUBLISHED`（`3007`）。
- 用快照的 `content_snapshot` 恢复文档元数据与正文，生成**新版本号**（不覆盖历史，保留完整回溯链），重新切片并置 `review_status=PENDING`。

### 2.11 知识切片（12～15）

`GET /knowledge/document/{id}/chunks?pageNum=1&pageSize=20&status=ENABLED`

`records[]`：`id`、`chunkIndex`、`title`、`content`、`contentPreview`、`tokenCount`、`overlapTokenCount`、`sectionPath`、`contextMeta`（对象：`scope` 适用范围 / `contraindication` 禁忌 / `evidenceLevel` 证据等级 / `keywords`）、`sourcePage`、`status`、`contentHash`、`embeddingStatus`、`createTime`。

`POST /knowledge/document/{id}/chunk/rebuild`

```json
{
  "minTokens": 500,
  "maxTokens": 800,
  "overlapTokens": 100,
  "splitBySection": true
}
```

**校验（需求 8 章）**：`minTokens ∈ [500,800]`、`maxTokens ∈ [500,800]` 且 `max >= min`、`overlapTokens ∈ [80,120]`，否则 `3009`。默认取 `medical.knowledge.chunk.*` 配置（500/800/100）。

切片规则：优先按章节/标题/段落切分；保留文档标题、来源、页码（`section_path` + `source_page`）；保留适用范围/禁忌/证据等级（`context_meta` JSONB）；不得跨医学主题合并（章节边界优先于长度）。重建会删除旧切片并重置 `embedding_status=NOT_INDEXED`（第三阶段向量化需重跑）。

`PUT /knowledge/chunk/{id}`：`title`、`content`、`contextMeta`、`sourcePage` 可编辑；编辑后 `content_hash` 重算、`embedding_status=NOT_INDEXED`；若文档已发布，编辑切片返回 `3007`（须先下线）。

`PUT /knowledge/chunk/{id}/status`：`{ "status": "ENABLED" | "DISABLED" }`，停用切片即时退出检索白名单。

### 2.12 解析任务（16～18）

`GET /knowledge/parse/task/{id}` 响应 `data`：

| 字段 | 说明 |
|---|---|
| id / documentId / fileId | 任务与关联对象 |
| status | `PENDING` / `PARSING` / `PARSED` / `FAILED` |
| stage | `UPLOADED` / `TYPE_CHECK` / `PARSE` / `CLEAN` / `EXTRACT` / `CHUNK` / `DONE`（对应 8 章流程） |
| progress | 0~100 |
| retryCount / maxRetry | 重试次数（默认 3） |
| chunkCount / tokenTotal | 切片结果统计 |
| errorMessage | 失败原因（不暴露堆栈） |
| startTime / finishTime / createTime | 时间 |

`GET /knowledge/parse/tasks?documentId=&status=&pageNum=&pageSize=`、`POST /knowledge/parse/task/{id}/retry`（仅 `FAILED` 可重试，超限返回 `3004`）。

### 2.13 审核列表与记录（19～20）

`GET /knowledge/review/todo?pageNum=&pageSize=&categoryId=` → 只返回 `parse_status=PARSED AND review_status=PENDING AND status!=PUBLISHED` 的文档。

`GET /knowledge/document/{id}/reviews` → `data[]`：`versionNo`、`result`、`opinion`、`reviewer`、`reviewTime`。

### 2.14 分类与标签（21～29）

`GET /knowledge/category/tree?categoryType=` 返回树形 `data[]`（`id`、`parentId`、`categoryCode`、`categoryName`、`categoryType`、`sortOrder`、`status`、`documentCount`、`children[]`），与 `init.sql` 的 10 个种子分类兼容。

`POST /knowledge/category`：`{ "parentId":"0", "categoryCode":"DISEASE_NEPHRO", "categoryName":"肾脏疾病", "categoryType":"DISEASE", "sortOrder":7 }`；`categoryCode` 唯一，`categoryType` 受 CHECK 约束。

`DELETE /knowledge/category/{id}`：存在子分类或已关联文档返回 `3010`；`PUT /knowledge/category/{id}/status` 支持 `ENABLED` / `DISABLED`（停用分类不直接改变视图，文档仍按自身状态检索；C 端分类接口过滤停用项）。

标签：`GET /knowledge/tag?keyword=`、`POST /knowledge/tag`、`PUT /knowledge/tag/{id}`、`DELETE /knowledge/tag/{id}`（被引用返回 `3014`）、`PUT /knowledge/document/{id}/tags` 请求 `{ "tagIds": ["1","2"] }`（全量覆盖关联）。

### 2.15 统计与审计（30～31）

`GET /knowledge/dashboard/overview` → `data`：`documentTotal`、`publishedTotal`、`pendingReviewTotal`、`parsingTotal`、`parseFailedTotal`、`chunkTotal`、`expiringSoonTotal`（30 天内到期）、`categoryTotal`、`tagTotal`、`recentDocuments[]`（最近 10 条）。

`GET /knowledge/audit-log/page?operator=&operation=&targetType=&startTime=&endTime=` → `records[]`：`operator`、`operation`、`targetType`、`targetId`、`detail`、`ip`、`createTime`。`detail` 中密码/敏感信息一律脱敏。

### 2.16 C 端公开只读接口（32～34，补充）

需求 2.1 的疾病/药品/检查百科与首页热门问题需以审核通过的知识库为数据源（替代 uni-app 端现有本地示例数据），故补充只读契约：

| 接口 | 参数 | 响应 |
|---|---|---|
| `GET /knowledge/public/categories` | `categoryType`（DISEASE / DRUG / EXAMINATION / ARTICLE） | 启用的分类树（含 `documentCount`） |
| `GET /knowledge/public/document/{id}` | — | 文档元数据 + 已启用切片列表，**仅 `status=PUBLISHED` 且 `review_status=APPROVED` 且在有效期内** |
| `GET /knowledge/public/search` | `keyword`（必填，`@Size(max=100)`）、`categoryType`、`pageNum`、`pageSize` | 命中切片摘要（标题、章节、页码、发布机构、版本、来源地址） |

> 公开接口强制走 `v_rag_eligible_chunks` 等价过滤条件，不返回草稿、驳回、下线、过期或停用内容；不返回文件内容与解析日志；响应带科普用途声明字段 `disclaimer`。

---

## 3. 状态机与流转规则

### 3.1 三组状态

| 组 | 取值 | 由谁驱动 |
|---|---|---|
| `parse_status` | `NONE → PENDING → PARSING → PARSED / FAILED` | 异步解析任务 |
| `review_status` | `PENDING → APPROVED / REJECTED`（修改或重新上传重置为 `PENDING`） | 审核接口 |
| `status` | `DRAFT → PUBLISHED → OFFLINE → PUBLISHED` | 发布 / 下线接口 |

```mermaid
stateDiagram-v2
    [*] --> DRAFT: 上传文档
    DRAFT --> DRAFT: 解析/切片/修改
    DRAFT --> PUBLISHED: 发布(需 APPROVED)
    PUBLISHED --> OFFLINE: 下线
    OFFLINE --> PUBLISHED: 重新发布(需 APPROVED)
    OFFLINE --> DRAFT: 修改/替换文件(重置 PENDING)
    DRAFT --> [*]: 删除
    OFFLINE --> [*]: 删除
```

### 3.2 操作前置条件矩阵

| 操作 | parse_status | review_status | status | 其他 |
|---|---|---|---|---|
| 修改元数据 | 任意 | 任意 | ≠ PUBLISHED | 生成新版本、重置 PENDING |
| 替换文件 / 重新切片 / 回滚 | 任意 | 任意 | ≠ PUBLISHED | 重置 PENDING，重跑解析 |
| 提交审核 | = PARSED | = PENDING | ≠ PUBLISHED | chunkCount > 0 |
| 审核 | = PARSED | = PENDING | ≠ PUBLISHED | 写审核记录 |
| 发布 | = PARSED | = APPROVED | DRAFT / OFFLINE | 有效期内、chunkCount > 0 |
| 下线 | 任意 | 任意 | = PUBLISHED | — |
| 删除 | 任意 | 任意 | ≠ PUBLISHED | 级联删切片，清理向量行 |
| 进入 RAG / C 端可见 | = PARSED | = APPROVED | = PUBLISHED | 切片 ENABLED 且在有效期内 |

### 3.3 上传→可检索全链路时序

```text
后台 POST /knowledge/document/upload
   ├─ 文件类型与安全检查（后缀/MIME/魔数/大小/SHA-256 去重）
   ├─ 落库：document(DRAFT,PENDING) + file + version(v1.0) + tag + audit_log
   └─ 返回 documentId / parseTaskId
        ↓ 异步
后台 GET /knowledge/parse/task/{id} 轮询
   └─ 文档解析 → 内容清洗 → 结构化提取 → 知识切片(500~800 Token / 80~120 重叠)
      → medical_chunk 写入 → parse_status=PARSED、chunk_count 回填
        ↓
REVIEWER POST /knowledge/document/{id}/review  (APPROVED)
        ↓
ADMIN   POST /knowledge/document/{id}/publish  (PUBLISHED)
        ↓
v_rag_eligible_chunks 自动纳入 → 第三阶段 RAG 检索 / C 端百科可见
```

---

## 4. 管理后台页面 ↔ 接口映射

| 后台页面（Vue3 + Element Plus） | 主要接口 |
|---|---|
| 登录 | `/auth/login`、`/auth/current` |
| 首页看板 | `/knowledge/dashboard/overview` |
| 知识分类管理 | `/knowledge/category/tree`、CRUD、`/status` |
| 文档列表 | `/knowledge/document/page`、`/knowledge/parse/tasks` |
| 文档上传 | `/knowledge/document/upload`、`/knowledge/parse/task/{id}` |
| 文档详情/编辑 | `/knowledge/document/{id}`、PUT、`/versions`、`/chunks`、`/tags` |
| 切片管理 | `/chunks`、`/chunk/rebuild`、`PUT /knowledge/chunk/{id}`、`/status` |
| 审核中心 | `/knowledge/review/todo`、`/review`、`/reviews` |
| 发布/版本 | `/publish`、`/offline`、`/file`、`/rollback` |
| 标签管理 | `/knowledge/tag` CRUD |
| 操作日志 | `/knowledge/audit-log/page` |

---

## 5. 配置项（第二阶段新增，写入 application.yml）

```yaml
medical:
  knowledge:
    upload:
      allowed-types: [pdf, doc, docx, txt, html, htm, xls, xlsx]
      max-file-size: 50MB          # 与 spring.servlet.multipart.max-file-size 一致
      storage: local               # local | minio（3.1 技术栈「MinIO 后续接入」）
      local-dir: ./data/knowledge
    chunk:
      min-tokens: 500
      max-tokens: 800
      overlap-tokens: 100
      split-by-section: true
    parse:
      async: true
      max-retry: 3
    review:
      require-parsed: true
    expiring-soon-days: 30
```

---

## 6. 验收方法（实现后执行）

```bash
# 1. 登录拿 token
TOKEN=$(curl -s -X POST http://localhost:8088/api/v1/auth/login \
  -H "Content-Type: application/json" -d '{"username":"admin","password":"******"}' | jq -r .data.token)

# 2. 上传文档（返回 documentId / parseTaskId）
curl -X POST http://localhost:8088/api/v1/knowledge/document/upload \
  -H "Authorization: Bearer $TOKEN" \
  -F "file=@./高血压科普.pdf" -F "title=高血压科普" -F "categoryId=101" \
  -F "publisher=国家心血管病中心" -F "effectiveDate=2026-01-01"

# 3. 轮询解析任务直到 status=PARSED
curl -H "Authorization: Bearer $TOKEN" \
  http://localhost:8088/api/v1/knowledge/parse/task/1954321000000000003

# 4. 查看切片（校验 500~800 Token、100 重叠、章节与页码）
curl -H "Authorization: Bearer $TOKEN" \
  "http://localhost:8088/api/v1/knowledge/document/1954321000000000001/chunks?pageSize=10"

# 5. 审核 → 发布
curl -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"result":"APPROVED","opinion":"符合科普要求"}' \
  http://localhost:8088/api/v1/knowledge/document/1954321000000000001/review
curl -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{}' http://localhost:8088/api/v1/knowledge/document/1954321000000000001/publish

# 6. 白名单与 C 端可见性验证
docker exec -it medical-qa-postgres psql -U medical_qa -d medical_qa \
  -c "SELECT count(*) FROM v_rag_eligible_chunks WHERE document_id=1954321000000000001;"
curl "http://localhost:8088/api/v1/knowledge/public/document/1954321000000000001"

# 7. 状态流转非法校验（未审核发布应返回 3006）
curl -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{}' http://localhost:8088/api/v1/knowledge/document/1954321000000000002/publish
```

**验收标准**：上传后产生 1 条文档 + 1 条文件 + 1 个 v1.0 版本 + 1 个解析任务；解析后切片长度与重叠符合 8 章要求且 `section_path`、`source_page`、`context_meta` 有值；审核与发布留痕可追溯；发布后视图命中、下线后视图为 0、删除后切片与向量行同步清理；未审核发布返回 `3006`；C 端公开接口不返回未审核/过期内容。

---

## 7. 与第一阶段的关系

- **不变**：`/api/v1/system/*`、`/api/v1/ai/*`（7.1 / 7.2）请求与响应结构完全不变；`Result` / `ResultCode` / `GlobalExceptionHandler` 复用，仅扩充错误码。
- **替换**：第一阶段 `MockKnowledgeRetriever` 的 Mock 语料在第三阶段切换为 `v_rag_eligible_chunks` 真实检索；第二阶段只负责把知识「合规地送入白名单」，不改动 RAG 业务层。
- **不变**：`InMemoryQaSessionStore`（会话持久化属第四阶段）。
- **新增依赖方向**：后台接口 → `knowledge/` 包（第一阶段已预留空目录）→ `entity` / `mapper` → PostgreSQL；文件存储先本地、预留 MinIO。

---

## 8. 实现与验证记录（2026-12-23）

### 8.1 代码落地

| 层 | 交付 |
|---|---|
| Controller（9 个，38 个端点） | `AuthController`、`DocumentController`、`ChunkController`、`ParseTaskController`、`ReviewController`、`CategoryController`、`TagController`、`DashboardController`、`PublicController` |
| Service（8 个） | `AuthService`、`AuditService`、`DocumentService`、`ChunkService`、`ParseTaskService`、`CategoryService`、`TagService`、`DashboardService`、`PublicKnowledgeService` |
| knowledge/（预留目录填充） | `KnowledgeFileService`（后缀/MIME/魔数/大小/SHA-256/本地存储/PDFBox·POI·jsoup 正文抽取）、`DocumentParseService`（异步 8 章流程、清洗、章节提取、切片、终态回写） |
| 基础设施 | `ResultCode` 扩充 3001~3014 / 4010、`PageResult`、`KnowledgeProperties`、`application.yml` 第 5 节配置、`LoginUser` / `AuthContext` / `RequireRole` / `AuthInterceptor` / `WebMvcConfig` / `AsyncConfig` / `AdminInitializer`、`TimeUtil` |
| DTO / VO | 15 个请求/查询 DTO + 17 个响应 VO（含 `PageResult`、树形分类、看板、公开只读） |
| pom 新增依赖 | `mybatis-plus-jsqlparser:3.5.12`、`spring-security-crypto`（BCrypt）、`pdfbox:3.0.3`、`poi:5.3.0` + `poi-ooxml` + `poi-scratchpad`、`jsoup:1.20.1` |

三态状态机与 3.2 前置条件矩阵在 `DocumentService` / `ChunkService` 中落实；所有写操作通过 `AuditService` 落 `sys_audit_log`（detail 脱敏）；权限矩阵由 `@RequireRole` + `AuthInterceptor` 保证。

### 8.2 真实执行验证

- `mvn clean test`：**BUILD SUCCESS**，137 个主源码、11 个测试类，`Tests run: 36, Failures: 0, Errors: 0, Skipped: 4`。新增 `Phase2ContractTest`（38 个端点反射核对、错误码、权限注解）与既有 `TableMappingTest`（17 实体 / 17 Mapper / 200 字段）。
- 在便携 **PostgreSQL 16.16 + pgvector 0.8.7**（已执行 `init.sql → V2 → V1`）上启动真实 jar，用 curl 执行 **50 项全链路验证，全部 PASS**：未登录 401、错误密码 401、登录与 current、分类/标签 CRUD、上传 → 异步解析 PARSED（stage=DONE / progress=100）→ 切片含 `section_path`/`context_meta`/`content_hash`、`3006` 未审核发布、审核与审核记录、发布后 C 端文档与搜索可见、看板与审计日志、`3007` 已发布重建切片、下线后公开接口 `3003`、`3009` 非法切片参数、`3014` 删除被引用标签、版本递增 v1.1 与回滚、替换文件、删除级联、退出后 token 失效。
- 验证脚本为临时文件 `C:\Users\zml\AppData\Local\Temp\mqa-pg\verify-api.ps1`（非交付物），可复现。

### 8.3 实现取舍与差异（对契约的补充说明）

- **认证**：token 为内存存储（`ConcurrentHashMap`，重启失效），未引入 JWT / Spring Security 框架；密码用 BCrypt 加盐哈希。`AdminInitializer` 在 `sys_user` 为空时创建演示管理员 `admin`，密码取自 `medical.knowledge.auth.default-admin-password`（默认 `CHANGE_ME_ADMIN_PASSWORD`），**生产环境必须覆盖该配置**。
- **切片**：`token_count` 以字符长度近似（中文科普场景 1 字≈1 Token）；短文本不足 500 时不强凑，`ChunkRebuildRequest` 的参数仍严格按 500~800 / 80~120 校验（3009）。章节边界优先于长度，不跨医学主题合并。
- **解析**：支持 PDF/DOC/DOCX/TXT/HTML/HTM/XLS/XLSX；魔数校验拒绝内容与扩展名不符的文件；`context_meta` 生成 scope / contraindication / evidenceLevel / keywords 并写 JSONB。
- **公开搜索**：走 `v_rag_eligible_chunks` 视图的关键词 ILIKE，中文全文检索 / Elasticsearch 仍属第三阶段（设计 5.1）。
- **审核流转**：按 3.2 矩阵，审核前置要求 `parse_status=PARSED`、`chunk_count>0`、`review_status=PENDING`；被驳回后修改元数据会重置为 `PENDING`，可再次提交审核。
- 第一阶段 `/api/v1/system/*`、`/api/v1/ai/*`、`InMemoryQaSessionStore`、`MockKnowledgeRetriever` 均未改动。
