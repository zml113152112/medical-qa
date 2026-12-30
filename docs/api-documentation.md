# API 文档（当前 · Docker 微服务）

> 统一经网关访问：`http://localhost:8088/api/v1`（管理后台/H5 的 `/api` 由 Nginx 反代到网关）。Swagger UI 仅 ADMIN 登录后可访问 `/swagger-ui.html`，OpenAPI JSON `/v3/api-docs`。第一阶段单体 Mock、内存会话等历史说明已删除。

## 1. 通用约定

统一响应结构（`com.medical.common.ApiResponse`，所有接口返回同一实体，`data` 为 `Object`）：

```json
{ "httpCode": 200, "code": 200, "success": true, "message": "success", "data": {}, "timestamp": 1734940800000 }
```

| 字段 | 说明 |
|---|---|
| httpCode | HTTP 语义状态码：200 成功；400 参数/业务请求有误；401 未登录/过期；403 无权限；404 不存在；405 方法不支持；500 服务或依赖异常 |
| code | 业务码：200 成功；401 未登录/过期；403 无权限；1001 参数校验失败；5001 模型供应商不可用（如 DeepSeek API Key 未配置） |
| success | 是否成功（等价于 `code == 200`） |
| message | 提示信息（业务失败时为可读原因） |
| data | 业务数据，失败时为 `null`（字段始终存在） |
| timestamp | 毫秒时间戳 |

- 传输层 HTTP 状态码统一为 200，前端依据响应体 `httpCode`（HTTP 语义）与 `code`（业务码）判断结果；管理端/小程序仍可沿用 `code === 200` 判断成功；
- 网关鉴权失败与拦截器鉴权失败同样返回上述结构（HTTP 200 + `httpCode=401/403`、`code=401/403`、`success=false`、`data=null`），管理端据此清理 token 跳登录；
- Controller 入参统一为 `com.medical.bo.*Bo` 接收体：JSON 请求体用 `@RequestBody Bo`，查询/表单参数用 `@ModelAttribute Bo`；路径变量仍用 `@PathVariable`，上传文件用 `@RequestParam MultipartFile`，认证头用 `@RequestHeader`；
- 例外：`GET /api/v1/mini/user/avatar/{filename}` 返回图片二进制流（`ResponseEntity<Resource>`），不套 JSON 包装；
- 鉴权请求头：`Authorization: Bearer <token>`（admin 登录写 Redis `medical:auth:token:<token>`，TTL 7200 秒）；
- 白名单（免登录）：`/api/v1/auth/login`、`/api/v1/system/health`，以及方法级：`POST /ai/chat`、`GET /ai/history`、`GET|DELETE /ai/session/**`、`POST|GET /ai/feedback`、`GET /knowledge/public/**`；
- 其余受保护接口仅要求登录；管理写操作要求 ADMIN、管理读取允许 ADMIN/REVIEWER（详见 `nacos-config/medical-qa-gateway.yaml` 的 `gateway.auth.rules`）；
- 所有 BIGINT 雪花 ID 以字符串传输；分页参数 `pageNum`（默认 1）、`pageSize`（默认 20）；时间格式 `yyyy-MM-dd HH:mm:ss`（GMT+8）。

### 错误码（节选）

| code | 含义 | code | 含义 |
|---:|---|---:|---|
| 200 | 成功 | 400 | 请求参数错误 |
| 401 | 未登录或登录已过期 | 403 | 当前角色无操作权限 |
| 404 | 资源不存在 | 500 | 服务端内部错误 |
| 1001 | 参数校验失败 | 1002 | 业务处理失败 |
| 2001 | 安全拒答 | 2002 | 资料不足 |
| 3001 | 文档不存在 | 3002 | 文件超过大小限制 |
| 3003 | 知识不存在或已下线 | 3004 | 文档解析失败 |
| 3005 | 非法状态流转 | 3006 | 审核未通过，禁止发布 |
| 3007 | 已发布文档禁止该操作 | 3008 | 版本不存在或回滚失败 |
| 3010 | 分类存在子分类或已关联文档 | 3011 | 文件重复（相同内容已存在） |
| 3012 | 解析任务不存在 | 3013 | 切片不存在 |
| 3014 | 标签已被引用 | 3101 | 向量维度与模型不一致 |
| 3103 | 向量化回填任务正在执行 | 4004 | 会话不存在 |
| 4010 | 文件存储不可用 | 5001 | 模型供应商不可用 |

## 2. 认证与系统

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/auth/login` | 免登录 | body `{username, password}`；返回 `{token, user:{id, username, nickname, roleCode, permissions[]}}` |
| POST | `/auth/logout` | 登录 | 删除 Redis 令牌 |
| GET | `/auth/current` | 登录 | 当前用户信息 |
| GET | `/system/health` | 免登录 | `{status:"UP", components:{database, redis, ...}}`；小程序首页探活 |
| GET | `/system/info` | ADMIN | 应用信息（名称、版本、阶段、模型 provider 等） |
| POST | `/system/token/count` | ADMIN | body `{text, model?}`，返回 `textLength/characters/cjkCharacters/otherCharacters/estimatedTokens/model/rule` |
| GET | `/system/token/usage?days=7` | ADMIN | 最近 1~90 天 AI 问答 Token 消耗；返回 `promptTokens/completionTokens/totalTokens/qaCount/sessionCount/realTokenCount/estimatedTokenCount/estimated/rule/daily[]` |

Token 统计优先读取 `qa_message` 中模型返回的真实 `usage`（`prompt_tokens/completion_tokens/total_tokens/model`），历史消息回退估算规则（中文/日韩/全角 1 字≈1 token，其他非空白 4 字符≈1 token）。

## 3. AI 问答接口

### POST `/ai/chat`（免登录；白名单 POST）

请求：`{ "sessionId": "可选，为空自动建会话", "question": "问题（≤500 字符）" }`

响应 `data`：`answer`（含免责声明）、`references[]`（`documentId/chunkId/title/chunkTitle/publisher/version/sourcePage`）、`disclaimer`、`provider`（如 `deepseek`）、`sessionId`、`messageId`、`blocked`（安全拒答）、`notice`（紧急症状提示）。

- 未配置模型 API Key 时返回 `code=5001`，提示在 Nacos `medical-qa-mini-service.yaml` 配置 `api-key`；
- 输入命中安全规则时 `blocked=true` 并给出拒答/紧急提示，不调用模型；
- 每次问答的 prompt/completion/total token 与模型名写入 `qa_message`；模型调用经 `medical-ai-common` 的 `OpenAiChatClient` 解析真实 usage。

### 会话与反馈

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/ai/history?limit=20` | 免登录（白名单 GET） | 最近会话与消息摘要 |
| GET | `/ai/session/{id}` | 免登录（白名单 GET） | 会话详情；不存在 `4004` |
| DELETE | `/ai/session/{id}` | 免登录（白名单 DELETE） | 删除会话及消息（级联引用） |
| POST | `/ai/feedback` | 免登录 | 提交回答反馈（如 `{messageId, rating, comment}`） |
| GET | `/ai/feedback?messageId=...` | 免登录 | 按消息查询反馈回执 |
| GET | `/ai/feedback/list` | ADMIN | 管理端反馈审核列表（路由 `medical-qa-admin-feedback`） |

## 4. 知识库接口（`/knowledge/**`）

C 端公开只读（免登录，强制白名单过滤，只返回审核通过 + 已发布 + 有效期内 + 启用分类）：

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/knowledge/public/categories?categoryType=` | 分类树（含 `documentCount`） |
| GET | `/knowledge/public/search?keyword=&categoryType=&pageNum=&pageSize=` | 关键词检索（白名单视图分页，返回 `records/total/pageNum/pageSize`） |
| GET | `/knowledge/public/document/{id}` | 文档详情（含章节切片与参考资料元信息）；不存在/未发布/已下线 `3003` |

管理端（登录 + 角色；写操作 ADMIN，读取 ADMIN/REVIEWER；分页/参数以 `phase2-api-design.md` 历史契约与 Swagger 为准）：

| 分组 | 接口 |
|---|---|
| 文档 | `POST /knowledge/document/upload`（multipart，返回 `documentId/parseTaskId`）、`GET /knowledge/document/page`、`GET/PUT/DELETE /knowledge/document/{id}`、`POST /knowledge/document/{id}/review|publish|offline`、`POST /knowledge/document/{id}/file`（替换文件）、`GET /knowledge/document/{id}/versions`、`POST /knowledge/document/{id}/version/{versionNo}/rollback`、`PUT /knowledge/document/{id}/tags` |
| 切片 | `GET /knowledge/document/{id}/chunks`、`POST /knowledge/document/{id}/chunk/rebuild`、`PUT /knowledge/chunk/{id}`、`PUT /knowledge/chunk/{id}/status` |
| 解析任务 | `GET /knowledge/parse/task/{id}`、`GET /knowledge/parse/tasks`、`POST /knowledge/parse/task/{id}/retry` |
| 审核 | `GET /knowledge/review/todo`、`GET /knowledge/document/{id}/reviews` |
| 分类/标签 | `/knowledge/category`（`tree`/CRUD/`status`）、`/knowledge/tag`（分页 `GET ?pageNum=&pageSize=&keyword=`，名称/编码前缀匹配，pageSize 上限 200；`GET /knowledge/tag/options?keyword=&limit=` 远程搜索，limit 上限 50；CRUD）、`POST /knowledge/tag/cleanup-orphans?graceDays=&dryRun=`（ADMIN，清理 `COLLECT_` 前缀且无文档引用的自动标签，默认宽限 7 天、支持 dryRun；另有每日 03:50 定时任务同逻辑清理，手工标签不清理）、`POST /knowledge/tag/merge`（ADMIN，body `{sourceId,targetId,dryRun}`，将源标签关联迁移到目标并去重、删除源标签，写审计 `TAG_MERGE`）、`GET /knowledge/tag/stats?hotLimit=`（容量统计 totalTags/autoTags/orphanAutoTags/capacityLevel/alerts 与热度 Top N，hotLimit 上限 50；名称规范化与白名单/别名/绑定上限治理见 `medical.knowledge.tag-governance`） |
| 统计/审计 | `GET /knowledge/dashboard/overview`、`GET /knowledge/audit-log/page`（PG 历史只读归档）、`GET /knowledge/audit/event-page`（ES 操作日志分页）、`GET /knowledge/analytics/search-gaps?days=&minCount=&size=`（零命中/低命中词聚合，采集方向）、`POST /knowledge/analytics/search-gap/draft`（生成采集建议草稿到 `data/collector/suggestions`，人工确认，不自动发布）；搜索事件与操作日志均写 ES 独立索引 `medical_search_event-*` / `medical_audit_event-*`，不落 PostgreSQL，详见 `docs/es-event-logging.md` |
| 向量化/RAG | `GET /knowledge/vectorization/status`、`POST /knowledge/vectorization/backfill`、`POST /knowledge/vectorization/reindex`、`GET /knowledge/rag/search?question=&topK=`（召回调试，ADMIN/REVIEWER）、`/knowledge/rag/es/**`（ES 同步状态与补偿，ADMIN） |
| 数据采集 | `GET /knowledge/collector/status`、`POST /knowledge/collector/run`（body 可传 `{source, limit, autoPublish}`；默认按 `auto-publish`，定时任务按 `scheduled-auto-publish`） |

文档处理状态机：上传 → `parse_task`（PENDING/PARSING/PARSED/FAILED）→ 切片 → 审核（PENDING/APPROVED/REJECTED）→ 发布（DRAFT/PUBLISHED/OFFLINE；发布需审核通过且生成版本，下线移出白名单）→ 向量化（`embedding_status=INDEXED`）→ ES 同步。

## 5. 问答业务时序（当前实现）

```text
POST /api/v1/ai/chat（经网关白名单 POST）
  → 参数校验（question 非空且 ≤ max-question-length）
  → 敏感信息脱敏（SensitiveInfoMasker）+ 输入安全检测（MedicalSafetyGuard.checkInput）
  → 会话创建/获取，先读历史再写当前 USER 消息（qa_message）
  → RAG 流水线：Dubbo 调用 knowledge-service 召回（ES BM25+kNN → PG 白名单回查；ES 故障回退 pgvector）
  → PromptTemplate 渲染（系统规则 + 历史对话 + 参考资料）
  → ModelProvider.chatWithUsage（默认 DeepSeek `deepseek-chat`，解析 usage）
  → 输出安全检测（异常拒答）
  → 落库 ASSISTANT 消息 / qa_reference / USER 消息 prompt_tokens
  → 返回 answer + references + disclaimer + provider + sessionId + messageId
```

安全约束：不诊断、不开处方、不指导调整剂量；资料不足明确说明；紧急症状提示 120/急诊；所有回答附科普用途声明；不向前端写入任何 API Key。
