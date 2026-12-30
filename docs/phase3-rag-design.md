# 第三阶段设计（RAG 智能检索与向量化回填 V3.1）

> 注：本文为第三阶段历史设计；当前检索默认已切到 Elasticsearch 8.17 双路召回（`RAG_RETRIEVER=es`，故障回退 pgvector），现网部署与验收见根目录 `README.md`、`docs/elasticsearch-kibana.md`、`docs/es-rag-retriever-plan.md`。
> 依据：需求规格说明书 V1.0 第 6.4 节、第 8 章「Embedding 向量化 → 向量存储 → 全文索引」、第 11 章「第三阶段：RAG 智能检索」、5.4 节数据库设计要求；配套 [phase2-api-design.md](phase2-api-design.md)、[phase2-database-design.md](phase2-database-design.md)、[architecture.md](architecture.md)。
> 前置状态：`init.sql → V2 → V1 → V3` 已真实执行。V1 曾把列设为 `vector(1536)`；**V3.1 起默认改为中文语义模型 `BAAI/bge-small-zh-v1.5`（512 维）**，`medical_chunk.embedding` 为 `vector(512)`，HNSW 余弦索引已重建；`v_rag_eligible_chunks` 为 24 列白名单视图；第二阶段 38 个端点已跑通。语义模型切换的完整过程见第 13 节。

---

## 1. 目标与边界

| 需求项 | 本阶段落地 |
|---|---|
| Embedding 模型接入 | `EmbeddingProvider` 接口不变，默认接入本地 BGE 中文语义模型（512 维，OpenAI 兼容 HTTP）；保留 1536 维离线哈希实现可回退，配置切换 |
| pgvector 向量检索 | `medical_chunk.embedding <=> :query::vector(:dimension)` 余弦距离（当前 512 维），HNSW 索引 |
| Elasticsearch 全文检索（按实际需求决定） | **不引入**，改用 PostgreSQL `pg_trgm` + ILIKE 词法检索；理由见 10.1 |
| 混合检索 | 词法 + 向量双路召回，加权融合打分，取 topK |
| Rerank 重排序 | 新增 `HybridRerankProvider`（命中词覆盖 + 标题/章节加权 + 召回分），配置可退回 Mock |
| 知识权限过滤 | 所有召回 SQL 以 `v_rag_eligible_chunks` 为入口/内连接，视图过滤条件不变 |
| 向量化回填 | 增量扫描、状态回写、启动/定时/手动三种触发，失败可重试 |

**不变**：`KnowledgeRetriever` / `RerankProvider` / `EmbeddingProvider` / `ModelProvider` 接口、`RagPipeline`、`QaService`、7.1 / 7.2 接口、第二阶段 38 个端点与三态状态机。新增能力通过**实现类替换 + 配置切换 + 新增接口**完成。

---

## 2. 架构与数据流

```text
                       ┌──────────── 管理后台 / 定时任务 / 启动事件 ────────────┐
                       │  POST /knowledge/vectorization/backfill               │
                       └───────────────────────┬────────────────────────────┘
                                               ▼
 medical_chunk(NOT_INDEXED / embedding IS NULL / 内容变更)  ──▶ EmbeddingProvider.embed()
                                               │                  │ openai-compatible(本地 BGE 512) / local-hash(1536)
                                               ▼                  ▼
                                 UPDATE embedding::vector(:dimension), embedding_status=INDEXED,
                                        indexed_time=now(), content_hash
                                               │
                                               ▼
用户问题 → 校验/脱敏/安全检测 → KnowledgeRetriever.retrieve(question, topK)
                                    ├─ 词法召回：v_rag_eligible_chunks + pg_trgm/ILIKE
                                    ├─ 向量召回：medical_chunk ⋈ 视图，ORDER BY embedding <=> query::vector
                                    └─ 加权融合（lexical / vector）→ topK 候选
                                 → RerankProvider.rerank → PromptTemplate → ModelProvider
                                 → 输出安全检测 → 答案 + 可追溯来源(ReferenceVO)
```

- 检索与回填**共享同一个 `EmbeddingProvider`**，保证「入库向量」与「查询向量」在同一向量空间（这是向量检索可用的前提）。
- 白名单视图是唯一的**知识权限过滤**入口；向量 SQL 也在基表上 `INNER JOIN` 视图，避免绕过审核/发布/有效期/启用状态。

---

## 3. Embedding 模型接入

`EmbeddingProvider.embed(String) → float[]` 接口不变，新增配置 `medical.ai.embedding.provider`：

| provider | 维度 | 依赖 | 适用 |
|---|---|---|---|
| `openai-compatible`（**默认**） | 由模型决定（默认本地 BGE 中文 512） | HTTP `/v1/embeddings` | 本地语义模型服务或 OpenAI / DeepSeek / 通义等兼容接口 |
| `local-hash` | 1536 | 无 | 无网络环境的工程链路验证；**确定性哈希向量，非语义模型**，回退时需配合 V1 的 `vector(1536)` |
| `mock` | 8 | 无 | 第一阶段实现，仅保留给单测与 H2 测试 profile |

**V3.1 默认语义模型**：`BAAI/bge-small-zh-v1.5`（ONNX / ONNX Runtime CPU 推理，512 维），由 `medical-ai/embedding-service` 以 OpenAI 兼容协议提供。中文语义向量为**稠密归一化向量**，语义相近但字面不同的文本余弦相似度显著高于无关文本；与 `local-hash` 的字符二元组稀疏桶向量是完全不同的向量空间，切换时必须执行 V3 维度迁移 + `/vectorization/reindex` 全量重建。

> 维度硬约束：**模型维度 = `medical.ai.embedding.dimension` = pgvector 列类型**，三者必须一致。`VectorizationService.backfill` 启动回填前用 `format_type(atttypid, atttypmod)` 核对列类型，不一致直接抛 `3101`（维度不匹配）并阻断写入，防止污染向量列；单条向量写入前再按 `dimension` 校验长度，不一致写 `embedding_status=FAILED`。SQL 中的 `::vector(N)` 已由配置注入，不再硬编码 1536。

---

## 4. 向量化回填

### 4.1 扫描条件（增量）

```sql
SELECT c.id, c.title, c.content, c.content_hash, c.embedding_status
FROM medical_chunk c
JOIN medical_document d ON d.id = c.document_id
WHERE c.status = 'ENABLED'
  AND (c.embedding_status IS NULL
       OR c.embedding_status <> 'INDEXED'
       OR c.embedding IS NULL)
ORDER BY c.create_time
LIMIT :batchSize
```

- `ChunkService.update` / `chunk/rebuild` / `replaceFile` / `rollback` 已把 `embedding_status` 重置为 `NOT_INDEXED` 并重算 `content_hash`，天然形成增量队列。
- `force=true`（`/reindex`）时忽略状态，对**全部启用切片**重新生成向量，用于切换 Embedding 模型后的全量重建。
- 停用切片（DISABLED）不回填；删除文档由外键级联清理切片行，HNSW 索引由 PostgreSQL 自动同步（落实 5.4 要求 6）。

### 4.2 状态

`NOT_INDEXED → (embed 成功) INDEXED / (异常) FAILED`；成功后写 `embedding`、`indexed_time`、`content_hash`（若为空则补算）、`update_time=now()`。失败写 `error` 计数与 `FAILED`，不写半截向量；下次回填仍可重试（受 `max-retry` 限制，超限仅记录日志，避免死循环）。

### 4.3 三种触发

| 触发 | 实现 | 默认 |
|---|---|---|
| 启动 | `@EventListener(ApplicationReadyEvent)` + `@Async` 延迟执行 | `on-startup=true` |
| 定时 | `@Scheduled(fixedDelayString = interval-ms)`，仅在 pgvector 模式注册 | `interval-ms=300000` |
| 手动 | `POST /knowledge/vectorization/backfill`（ADMIN） | 随时 |

三者共用同一个 `VectorizationService.backfill(...)`，内部用**同步锁/原子标记**避免并发重复回填。

### 4.4 写入 SQL（VectorStringTypeHandler）

```sql
UPDATE medical_chunk
SET embedding = #{vector,typeHandler=com.medical.common.VectorStringTypeHandler}::vector(${dimension}),
    embedding_status = 'INDEXED',
    indexed_time = #{indexedTime},
    content_hash = COALESCE(#{contentHash}, content_hash),
    update_time = now()
WHERE id = #{id}
```

> `vector` 类型不能用 `setString` 写入；`VectorStringTypeHandler` 用 `setObject(i, "[0.1,...]", Types.OTHER)` 让 PG 走向量输入函数，与 `JsonbStringTypeHandler` 处理 JSONB 是同一套路。`${dimension}` 由 `medical.ai.embedding.dimension` 注入（当前 512），V3.1 起不再硬编码 1536。

---

## 5. 混合检索

### 5.1 词法召回（全文索引的 PostgreSQL 落地）

```sql
SELECT chunk_id, document_id, chunk_title, content, source, publisher, version,
       source_page, document_title, section_path,
       GREATEST(similarity(content, #{question}), similarity(chunk_title, #{question})) AS lexical_score
FROM v_rag_eligible_chunks
WHERE content ILIKE CONCAT('%', #{keyword}, '%')
   OR chunk_title ILIKE CONCAT('%', #{keyword}, '%')
   OR similarity(content, #{question}) > #{threshold}
ORDER BY lexical_score DESC
LIMIT :candidateSize
```

`pg_trgm` 扩展与 `idx_medical_chunk_content_trgm` 已在 `init.sql` 建立；中文场景用字/词二元组相似度 + ILIKE 子串召回，避免引入 Elasticsearch 的运维成本（需求允许「按实际需求决定」）。

### 5.2 向量召回

```sql
SELECT c.id, c.title, c.content, 1 - (c.embedding <=> #{qv}::vector(${dimension})) AS vector_score,
       v.chunk_title, v.document_title, v.source, v.publisher, v.version, v.source_page, v.section_path
FROM medical_chunk c
INNER JOIN v_rag_eligible_chunks v ON v.chunk_id = c.id
WHERE c.embedding IS NOT NULL
ORDER BY c.embedding <=> #{qv}::vector(${dimension})
LIMIT :candidateSize
```

`<=>` 为 pgvector 余弦距离，`1 - distance` 即余弦相似度（向量已归一化）；HNSW + `vector_cosine_ops` 索引由 V1 建立、V3 随列类型变更重建。

### 5.3 融合打分

以 `chunkId` 合并两路候选：

```
score = lexicalWeight × norm(lexicalScore) + vectorWeight × norm(vectorScore)
```

默认 `lexicalWeight=0.45`、`vectorWeight=0.55`（可在 `medical.rag.*` 调整）；`norm` 为 0~1 截断。低于 `min-score`（默认 0.12）的候选丢弃，避免「资料不足」时被弱相关片段污染。最终按 `score` 降序取 `topK`，转换为 `KnowledgeCandidate`（保留 source / publisher / version / sourcePage，满足可追溯引用）。

### 5.4 权限过滤

- 两路 SQL 都从 `v_rag_eligible_chunks` 出发（或 INNER JOIN），视图条件：切片 ENABLED + 文档 APPROVED + PUBLISHED + 有效期内。
- `RagPipeline` 拿到候选后不改过滤逻辑；`QaServiceImpl.toReferences` 直接把候选转换为来源，回答天然只引用合规知识。

---

## 6. Rerank 重排序

`HybridRerankProvider`（`medical.rag.rerank=hybrid`，默认）：在召回分基础上叠加**标题命中加权、章节/来源加权、问题关键词覆盖率**做精排；`medical.rag.rerank=mock` 可退回第一阶段二元组重排。真实 Cross-Encoder 属第四阶段「接入选定的大模型」范畴，接口已预留。

---

## 7. 配置（application.yml）

```yaml
medical:
  ai:
    provider: mock
    embedding:
      provider: openai-compatible   # 默认本地语义模型 | local-hash（回退 1536 维）| mock
      dimension: 512                # 必须与 pgvector 列类型一致（V3 后为 512）
      openai:
        base-url: http://127.0.0.1:8090/v1       # 本地 embedding-service
        api-key: ${EMBEDDING_API_KEY}   # 与 deploy/docker/.env 的 EMBEDDING_API_KEY 同源，禁止弱默认值
        model: BAAI/bge-small-zh-v1.5
        timeout-seconds: 30
  rag:
    retriever: pgvector             # pgvector | mock（测试 profile 固定 mock）
    rerank: hybrid                  # hybrid | mock
    candidate-size: 20
    lexical-weight: 0.45
    vector-weight: 0.55
    min-score: 0.12
    vectorization:
      enabled: true
      on-startup: true
      interval-ms: 300000
      batch-size: 100
      max-retry: 3
```

> 单元测试使用 H2（无 pgvector / `::vector` / pg_trgm），`application-test.yml` 强制 `medical.rag.retriever: mock`、`medical.ai.embedding.provider: mock`，保证第一阶段契约测试继续通过。

---

## 8. 新增接口

| 请求方式 | 接口 | 权限 | 说明 |
|---|---|---|---|
| GET | `/knowledge/vectorization/status` | ADMIN, REVIEWER | 总数 / 已向量化 / 待向量化 / 失败 / 覆盖率 / 供应商 / 维度 / 最近回填结果 |
| POST | `/knowledge/vectorization/backfill` | ADMIN | 增量回填，body `{ "force": false, "limit": 100 }` |
| POST | `/knowledge/vectorization/reindex` | ADMIN | 全量强制重建（切换 Embedding 模型后） |
| GET | `/knowledge/rag/search` | ADMIN, REVIEWER | 混合检索调试，`question`、`topK`，返回候选与分数（不调用大模型） |

新增错误码：`3101 向量维度不匹配`、`3102 Embedding 供应商不可用`、`3103 回填任务正在执行`。

---

## 9. 管理后台

新增「向量化与 RAG」页面（`/vectorization`）：状态卡、覆盖率进度、供应商/维度信息、回填结果明细、混合检索调试（输入问题查看词法/向量/融合分与来源）。
菜单对 ADMIN 与 REVIEWER 均可见；**增量回填 / 全量重建按钮仅 ADMIN**（与后端 `@RequireRole` 一致），REVIEWER 可查看状态与调试检索。

---

## 10. 实现取舍与差异

1. **不引入 Elasticsearch**：需求明确「按实际需求决定」；`pg_trgm` GIN 索引 + ILIKE 已满足中文子串与相似度召回，避免额外中间件、同步链路与运维成本。若后续语料规模/分词需求上升，可只替换词法召回实现，`KnowledgeRetriever` 接口不变。
2. **语义模型本地化（V3.1 修订）**：V3.0 默认 `local-hash`（1536 维确定性向量）仅用于无密钥跑通链路；V3.1 起改为本地 ONNX 中文语义模型（512 维），既无云端密钥依赖又具备真实语义能力，代价是需先启动 `embedding-service`（约 95MB 模型权重）并执行 V3 迁移。仍可通过环境变量一键回退 `local-hash` + V1 的 1536 维列。
3. **视图 JOIN 与 HNSW**：向量召回在基表上排序再与视图内连接，保证权限过滤；HNSW 索引是否命中由优化器决定，数据量小时顺序扫描同样正确。
4. **不改变 RAG 业务层骨架**：`RagPipeline` / `PromptTemplate` / `QaServiceImpl` / 7.2 接口零改动，符合架构文档第 10 节「阶段三替换实现、接口不变」。
5. **回填与发布解耦**：第二阶段发布不阻塞等待向量化；回填由启动/定时/手动触发，发布后最多一个定时周期进入向量召回，词法召回立即可用。
6. **V1 一次性警告沿用**：`V1__pgvector_embedding.sql` 二次执行会清空向量列，切换向量模型时用 `/reindex` 而不是重跑 V1。

---

## 11. 验收方法（实现后执行）

```bash
# 1. 登录
TOKEN=$(curl -s -X POST http://localhost:8088/api/v1/auth/login -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"CHANGE_ME_ADMIN_PASSWORD"}' | jq -r .data.token)

# 2. 准备合规知识：上传 → 解析 → 审核 → 发布（见 phase2-api-design.md 第 6 节）
# 3. 查看回填前状态（应为 NOT_INDEXED）
curl -H "Authorization: Bearer $TOKEN" http://localhost:8088/api/v1/knowledge/vectorization/status

# 4. 触发增量回填
curl -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"force":false,"limit":100}' http://localhost:8088/api/v1/knowledge/vectorization/backfill

# 5. 校验库内向量
psql -c "SELECT count(*) FROM medical_chunk WHERE embedding IS NOT NULL AND embedding_status='INDEXED';"
psql -c "SELECT 1 - (embedding <=> (SELECT embedding FROM medical_chunk WHERE embedding IS NOT NULL LIMIT 1)) FROM medical_chunk LIMIT 1;"

# 6. 混合检索调试（应返回白名单内切片及分数）
curl -H "Authorization: Bearer $TOKEN" \
  "http://localhost:8088/api/v1/knowledge/rag/search?question=什么是高血压&topK=3"

# 7. AI 问答应引用真实切片 ID（不再是 MOCK-CHUNK-*）
curl -X POST -H "Content-Type: application/json" -d '{"question":"什么是高血压？"}' \
  http://localhost:8088/api/v1/ai/chat

# 8. 权限过滤：下线文档后 /rag/search 与 7.2 问答均不得再返回该切片
```

**验收标准**：回填后 `INDEXED` 切片数与启用切片数一致；`embedding` 维度与 `dbVectorType` 一致且余弦距离可计算；语义近义问句（无字面重叠）可由向量召回命中正确主题；`/rag/search` 候选全部来自 `v_rag_eligible_chunks`；7.2 回答的 `references[].chunkId` 为真实雪花 ID；下线/过期/停用内容不进入候选；`mvn clean test` 与第一阶段契约测试保持通过。

---

## 12. 实现与验证记录（2026-12-23）

### 12.1 代码落地

| 层 | 交付 |
|---|---|
| 配置 | `RagProperties`、`EmbeddingProperties`、`application.yml` 新增 `medical.rag.*` / `medical.ai.embedding.*`；`application-test.yml` 固定 mock 实现以兼容 H2 |
| Embedding | `LocalHashEmbeddingProvider`（默认，1536 维确定性归一化）、`OpenAiCompatibleEmbeddingProvider`（OpenAI 兼容 `/v1/embeddings`）、`MockEmbeddingProvider` 改为 `medical.ai.embedding.provider=mock` 条件装配 |
| 向量写入 | `VectorStringTypeHandler`（`setObject(..., Types.OTHER)`）、`VectorizationMapper`（增量扫描 / 全量扫描 / `UPDATE ... ::vector(1536)` / 状态回写 / 覆盖率统计） |
| 回填服务 | `VectorizationService`（并发锁、增量/全量、维度校验、失败计数与重试上限、审计日志、lastResult），`VectorizationScheduler`（启动事件 + 定时 + `@EnableScheduling`，仅 pgvector 模式注册） |
| 混合检索 | `RagSearchMapper`（pg_trgm 词法 + HNSW 余弦向量，均走白名单视图）、`HybridSearchService`（双路召回 + 加权融合 + min-score 过滤 + 关键词抽取）、`HybridHit`、`PgVectorKnowledgeRetriever`、`HybridRerankProvider` |
| 接口与页面 | `VectorizationController`（4 个方法含 backfill/reindex）、`RagDebugController`、错误码 3101~3103、VO/DTO 4 个；后台 `src/api/vectorization.js` + `VectorizationView.vue` + 路由菜单 |
| 条件化切换 | `MockKnowledgeRetriever` → `medical.rag.retriever=mock`；`MockRerankProvider` → `medical.rag.rerank=mock`；`RagPipeline` / `QaService` / 7.1 / 7.2 / 第二阶段 38 端点**零改动** |

### 12.2 真实执行验证

- `mvn clean package` **BUILD SUCCESS**：156 个主源码、12 个测试类，`Tests run: 42, Failures: 0, Errors: 0, Skipped: 4`；新增 `Phase3ContractTest`（6 项：类存在性、错误码、条件注解互斥、端点、本地向量算法、配置默认值）。
- 便携 **PostgreSQL 16.16 + pgvector 0.8.7**（`init.sql → V2 → V1`）上启动真实 jar，用 Node 脚本执行 **23 项全链路验证，23 PASS / 0 FAIL**：登录 → 上传中文知识 txt → 异步解析出 6 个切片 → 审核 → 发布（白名单 6）→ 回填前 pending=6 → 增量回填 indexed=6 / failed=0 → 库内 `vector_dims=1536` 且余弦相似度=1 → 覆盖率 100% → 混合检索 5 命中（词法 0.5 / 向量 0.4349 / 融合 0.4642）→ AI 问答引用 3 个真实雪花 ID → Vite 代理可访问新接口 → 下线后检索 0 命中且问答不再引用 → 重新发布 → 全量重建 force=true 成功。验证脚本 `Temp/mqa-pg/verify-phase3.js`（非交付物）。
- 前端 `npm run build` **BUILD SUCCESS**，`VectorizationView` 已按需分包。

### 12.3 实现取舍补充

- 词法召回的 `lexical_score` 取 `GREATEST(similarity(...), ILIKE 命中 0.5)`，让中文子串命中成为强信号；pg_trgm 的 `similarity` 对中文长句偏弱，若仅用阈值会漏召回。
- 两路召回各自异常时**降级**为单路检索（记 WARN），避免 Embedding 服务临时不可用导致 7.2 问答整体失败。
- 回填与检索共用同一 `EmbeddingProvider`；切换 `openai-compatible` 后必须调用 `/reindex`，否则入库与查询向量空间不一致。
- 启动异步回填延迟 1.5 秒，避开 `@Scheduled` 首次执行与 `ApplicationReadyEvent` 撞锁；并发由 `AtomicBoolean` 保证，重复触发返回 3103。
- 调试接口 `/knowledge/rag/search` 不调用大模型，仅返回候选与打分明细，便于核对白名单过滤与融合权重。

---

## 13. V3.1：把 1536 维哈希向量换成中文语义模型（2026-12-23 追加）

### 13.1 目标与方案

V3.0 用 `local-hash`（1536 维字符二元组哈希）在无密钥环境跑通链路，但**不是语义模型**：字面不同的近义表述无法靠向量召回。本次把默认 Embedding 换成真实语义模型 `BAAI/bge-small-zh-v1.5`（ONNX，512 维，中文 BERT 语义向量），并保留完全离线的可复现路径：

| 变更 | 交付 |
|---|---|
| 本地语义模型服务 | `medical-ai/embedding-service/`：`app.py`（FastAPI + ONNX Runtime + tokenizers，CLS pooling + L2 归一化，OpenAI 兼容 `/v1/embeddings`、`/health`）、`download_model.py`（hf-mirror 下载约 95MB 权重）、`requirements.txt`、`README.md` |
| 维度迁移 | `sql/migration/V3__embedding_semantic_512.sql`：`vector(1536) → vector(512)`、重建 HNSW 余弦索引、重置 `embedding_status=NOT_INDEXED` / `indexed_time`，视图不含 embedding 列故无需重建 |
| 维度配置化 | `VectorizationMapper` / `RagSearchMapper` 的 `::vector(1536)` 改为 `${dimension}` 注入；`EmbeddingProperties.dimension` 默认 512；`application.yml` 默认 `provider=openai-compatible`、`base-url=http://127.0.0.1:8090/v1`、`model=BAAI/bge-small-zh-v1.5` |
| 一致性防护 | `VectorizationService.backfill` 回填前用 `format_type(atttypid, atttypmod)` 核对库列类型与配置维度，不一致抛 `3101` 阻断写入；`/vectorization/status` 新增 `dbVectorType`；后台页面维度不一致显示红色告警 |
| 回归测试 | `Phase3ContractTest` 调整默认维度断言并显式演示回退 `local-hash` 需 `setDimension(1536)`；H2 测试 profile 仍固定 mock |

**切换三步（缺一不可）**：① 执行 V3 维度迁移；② 配置 `medical.ai.embedding.dimension` 与新模型一致；③ `POST /knowledge/vectorization/reindex` 全量重建（旧向量空间不可复用）。

### 13.2 真实执行与验证

现网启动：Docker 全栈（`Docker启动.bat`），`embedding-service`、PostgreSQL、Redis、MinIO、Nacos、Gateway 8088 均由容器编排。向量列已由 `vector(1536)` 迁移为 `vector(512)`，待向量化切片由后端启动异步回填。

- `mvn clean package` **BUILD SUCCESS**：`Tests run: 42, Failures: 0, Errors: 0, Skipped: 4`；前端 `npm run build` **BUILD SUCCESS**。
- **31 项语义模型全链路联调，31 PASS / 0 FAIL**（`Temp/mqa-pg/verify-phase3-semantic.js`，非交付物）：语义服务健康与归一化向量、句对语义区分度、供应商/维度/库列类型三者一致、上传新中文知识（6 切片）→ 解析 → 审核 → 发布 → 全量重建 18 条 0 失败 → 库内 `vector_dims=512` 且余弦可计算 → 覆盖率 100% → 语义近义检索 → AI 问答引用真实雪花 ID → Vite 代理 → 下线白名单过滤 → 增量无待办 → 再次全量重建。

**语义效果实测**（这是与 V3.0 的本质差异）：

| 指标 | 实测 |
|---|---|
| 语义相近句 vs 无关句余弦 | `0.7409` vs `0.5338`（差 0.207） |
| 库内向量稠密度 | 512 维零值占比 **0.00%**（哈希向量为大量零值的稀疏桶） |
| 近义问句「血液里葡萄糖长期偏高属于哪一类慢性疾病」 | 词法分 **0**（无字面重叠），向量分 **0.6721**，首位命中「第一章 糖尿病与血糖管理常识」 |
| 另一同义表述「血糖长期偏高算慢性代谢病吗」 | 命中同主题切片，验证语义泛化 |
| 词法路回归 | 「血常规检查」命中词法分 0.5，可追溯字段（publisher / version / sourcePage）齐全 |

即：**字面不匹配时由语义向量兜底，字面匹配时词法与向量双路融合**，白名单权限过滤、状态机、RAG 业务层与第二阶段 38 端点均零改动。

### 13.3 回退与云端替换

- 回退离线哈希：`EMBEDDING_PROVIDER=local-hash EMBEDDING_DIMENSION=1536`，并把 V3 脚本中的 512 改回 1536 重新执行（或直接重跑 V1），再 `/reindex`。
- 换云端语义模型（如 1536 维 `text-embedding-3-small`）：改 `EMBEDDING_BASE_URL` / `EMBEDDING_API_KEY` / `EMBEDDING_MODEL` / `EMBEDDING_DIMENSION`，并确保库列类型匹配（1536 维时无需 V3），最后 `/reindex`。
- 注意：`embedding-service` 未在 8090 启动时，回填会写 `FAILED`、检索降级为纯词法（两路召回各自异常降级），应用本身仍可启动；这是刻意的可用性设计。
