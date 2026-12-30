# RAG 召回合到 Elasticsearch —— EsRetriever 方案

> 版本：方案稿 v1（2026-12-25）· 状态：**已实施并验收通过（P0 + P1，32 PASS / 0 FAIL）**
> 适用范围：`medical-ai-knowledge-service`（8083）RAG 召回路；Dubbo 契约 `KnowledgeRetrievalDubboService` 与 `KnowledgeCandidate` 结构**不变**。
> 实施结果与差异见文末第 11 节。

## 1. 目标与边界

| 项 | 内容 |
|---|---|
| 目标 | 问答召回（BM25 中文全文 + 512 维 kNN）改走 ES 8.17 读别名 `medical_chunk_read`，替代 PostgreSQL 的 `pg_trgm` + `pgvector` 两路 SQL |
| 不变 | `RagRetrievalService` 的「召回 6 候选 → Rerank → 取 topK」流程、Dubbo 接口、`KnowledgeCandidate`、mini-service `RagPipeline` |
| 真源 | PostgreSQL 仍是唯一数据真源；ES 只是可重建的检索副本 |
| 可回退 | `medical.rag.retriever` 一键切回 `pgvector`；ES 故障时自动降级到现网 PG 召回 |
| 不在本期 | 不改 Prompt / LLM / 会话；不做 ES 安全认证（沿用演示模式）；不做多节点集群 |

## 2. 总体架构

```
mini-service AiChat ──Dubbo──▶ RagRetrievalService（召回 6 → Rerank → topK）
                                     │ KnowledgeRetriever
                                     ▼
                              EsKnowledgeRetriever（retriever=es）
                                     │
                        ┌────────────┴─────────────┐
                        ▼                          ▼
                 EsHybridSearchService        （异常降级）
                  ├─ BM25 查询（IK）             └──▶ HybridSearchService（pgvector 原实现）
                  ├─ kNN 查询（512 维 cosine）
                  └─ PG 白名单回查（v_rag_eligible_chunks，内容/合规以 PG 为准）

写路径（knowledge-service 内，事务提交后触发）：
  DocumentService.publish / offline / delete / update
  ChunkService.update
  VectorizationService.backfill / reindex 完成
        └─▶ ChunkIndexEvent(afterCommit) ─▶ EsSyncService ─▶ ES 写别名 medical_chunk_write（pipeline + refresh=wait_for）
  另有：@Scheduled 定时补偿（chunk_id + content_hash 差异比对）与 ADMIN 全量重建接口
```

设计要点一句话：**ES 负责「找得到」，PG 负责「给得对」**。ES 只返回 `chunk_id` 与分数，命中后回查 PG 白名单视图，用 PG 行组装 `HybridHit`：既兜住「已下线/已撤回/已过期」的副本滞后，又保证最终答案引用的正文永远是真源数据。

## 3. 检索实现

### 3.1 抽象与装配

| 组件 | 类型 | 说明 |
|---|---|---|
| `HybridSearchEngine` | 新增接口 | `List<HybridHit> search(String question, int topK)`、`String name()` |
| `HybridSearchService` | 现有类，`implements HybridSearchEngine` | 始终装配（`name()="pgvector"`），ES 模式的降级实现，同时继续服务 `RagDebugController`（未切 ES 时） |
| `EsHybridSearchService` | 新增 `@Service @Primary @ConditionalOnProperty(prefix="medical.rag", name="retriever", havingValue="es")` | ES 双路召回 + 融合 + 回查 + 降级 |
| `EsKnowledgeRetriever` | 新增 `@Component`，`havingValue="es"` | 把 `EsHybridSearchService.search` 映射为 `KnowledgeCandidate`（同 `PgVectorKnowledgeRetriever` 的 `HybridHit::toCandidate`） |
| `PgVectorKnowledgeRetriever` | 现有 `havingValue="pgvector", matchIfMissing=true` | 不动 |
| `EsSearchClient` | 新增接口 + `RestEsSearchClient`（Spring 6 `RestClient`，**无需新增 Maven 依赖**） | `bm25(query, size)` / `knn(vector, k, numCandidates)`；`StubEsSearchClient` 供单测 |
| `EsProperties` | 新增 `@ConfigurationProperties("medical.rag.es")` | 见第 6 节 |

`RagDebugController` 改为注入 `HybridSearchEngine`（`@Primary` 自动路由到当前引擎），`RagSearchHitVO` 增加 `retriever` 字段与可选 `rawLexicalScore`，便于对照调试。

### 3.2 请求构造（es 模式）

**词法路**（`POST {read-alias}/_search`）：

```json
{
  "size": 24,
  "_source": ["chunk_id"],
  "query": {
    "bool": {
      "must": [{ "multi_match": {
        "query": "高血压患者每天盐摄入量",
        "fields": ["chunk_title^3", "document_title^2", "section_path^2", "content^1"],
        "type": "best_fields", "tie_breaker": 0.3
      }}],
      "filter": [
        { "term": { "review_status": "APPROVED" } },
        { "term": { "status": "PUBLISHED" } },
        { "bool": { "should": [
            { "range": { "expire_date": { "gte": "now" } } },
            { "bool": { "must_not": { "exists": { "field": "expire_date" } } } }
        ], "minimum_should_match": 1 } }
      ]
    }
  }
}
```

**向量路**（同一别名，`knn` 顶层语法）：

```json
{
  "size": 24,
  "_source": ["chunk_id"],
  "knn": {
    "field": "embedding",
    "query_vector": [ /* EmbeddingProvider.embed(question)，512 维 */ ],
    "k": 24,
    "num_candidates": 100,
    "filter": { "bool": { "must": [ /* 同上的 3 个合规过滤条件 */ ] } }
  }
}
```

- 两路**并发**执行（`CompletableFuture`，独立超时 800ms），一路失败只降级该路，两路都失败 → 整体回退 `HybridSearchService.search`（pgvector）。
- 过滤条件对齐 `v_rag_eligible_chunks` 视图定义（`review_status` / `status` / `expire_date`，若视图还约束 `effective_date` 一并补上）；它只是加速与粗筛，最终合规由 3.4 回查兜底。
- 规模：`size = min(max(topK * 4, candidateSize), 100)`，与现有 `HybridSearchService` 取数口径一致。

### 3.3 打分归一化与融合（保持与现网同一套阈值）

| 分路 | ES 原始分 | 归一到 [0,1] |
|---|---|---|
| 向量 | kNN `_score = (1 + cos) / 2` | `vectorScore = clamp(2 * _score - 1)`，等价于 PG 的 `1 - (embedding <=> q)` |
| 词法 | BM25 `_score` 无上界 | 批内最大归一 `lexicalScore = _score / max(_score)`（保序、有界；可选 `saturate`：`s/(s+k)`） |

融合沿用现有公式与参数：`score = 0.45 * lexicalScore + 0.55 * vectorScore`，`score < minScore(0.12)` 丢弃，按 `score` 降序取 `topK` → 交给 `HybridRerankProvider`（`0.65*检索分 + 0.15*标题 + 0.10*覆盖 + 0.10*bigram`），这套权重不需要重标。

`fusion` 预留 `rrf` 档（ES 8.17 `retrievers.rrf` 单请求融合，省一次往返），但 **v1 默认 `weighted`**：RRF 分数量纲不同，会破坏 `minScore` 与 Rerank 0.65 权重标定，需单独做一轮标定后再启用。

### 3.4 白名单回查（关键合规闸门）

```java
@Select("<script>SELECT * FROM v_rag_eligible_chunks WHERE chunk_id IN " +
        "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
List<RagEligibleChunk> selectEligibleByIds(@Param("ids") Collection<Long> ids);
```

- ES 命中的候选 ID 取并集（≤ ~40 个）做一次 `IN` 回查；回查不到（已下线 / 已撤回 / 已过期 / 未审核）→ **直接丢弃**。
- 回查到的行用来组装 `HybridHit` 的 `chunkId`、`documentId`、`title`、`content`、`documentTitle`、`source`、`publisher`、`version`、`sourcePage`、`sectionPath`，**不采用 ES `_source` 里的正文**（`_source` 只取 `chunk_id`，同时减小响应体）。
- 回查结果按 `chunk_id` 建 Map，未在 ES 命中但不在回查结果中的丢弃；保持 `lexicalScore` / `vectorScore` 映射不变。

### 3.5 降级策略

| 场景 | 行为 |
|---|---|
| 单路失败（超时/异常/非 200） | 只使用另一路结果，日志 WARN |
| 两路均失败，或 embedding 服务不可用 | 记录 WARN，委托 `HybridSearchService.search(question, topK)`（pgvector 现网实现） |
| PG 回查失败 | 返回空列表（保守，不返回未经验证的 ES 命中），WARN |
| `medical.rag.es.fallback: none` | 两路均失败时返回空（不回退 PG），用于纯 ES 演练 |

## 4. 索引同步（让 ES 副本实时、可修复）

### 4.1 新增组件

| 组件 | 职责 |
|---|---|
| `EsIndexService`（Java） | `upsertChunks(Collection<Long> chunkIds)`：查 `v_rag_eligible_chunks` + `medical_chunk.embedding`，按 `_id=chunk_id` 写 `medical_chunk_write`（带 `pipeline=medical_chunk_pipeline`、`refresh=wait_for`、`content_hash`、`updated_at`）；`deleteByDocument(documentId)` / `deleteChunks(chunkIds)`：`delete_by_query` + `refresh=true` |
| `EsSyncService` | 事件监听（`@TransactionalEventListener(phase=AFTER_COMMIT)`，失败仅记日志不影响主流程）+ `@Scheduled` 补偿 + 全量重建 |
| `ChunkIndexEvent` | `record ChunkIndexEvent(Long documentId, Set<Long> chunkIds, boolean deleteOnly)` |
| `RagEsAdminController` | `POST /api/v1/knowledge/rag/es/reindex`（ADMIN，异步）、`GET /api/v1/knowledge/rag/es/sync-status`（ADMIN） |

### 4.2 触发点

| 业务动作 | 位置 | ES 动作 |
|---|---|---|
| 发布 | `DocumentService.publish` | `upsertChunks(文档全部已向量化切片)` |
| 下线 / 删除 | `DocumentService.offline` / `delete` | `deleteByDocument(documentId)` |
| 审核驳回（曾发布的） | `DocumentService.review` | `deleteByDocument(documentId)` |
| 编辑文档（内容/分类/有效期变更） | `DocumentService.update` | 先 `deleteByDocument`，再按当前状态决定是否 `upsertChunks` |
| 编辑切片 | `ChunkService.update` | 该 `chunk_id` upsert 或删除（不再合规时） |
| 向量回填/重建完成 | `VectorizationService.backfill` / `reindex` | 对本次 `indexed` 的 chunk 批量 upsert（只写合规切片） |
| 定时补偿（默认 5 分钟） | `EsSyncService.compensate()` | 对比 PG（`chunk_id, content_hash`）与 ES（`_source: [chunk_id, content_hash]`），缺失/变脏 → upsert，多余 → delete |
| 全量重建 | `POST .../es/reindex` 或 `node scripts/es-import.js --from-db` | 清空并重灌（幂等） |

> ES 不进 `knowledge` 的硬 `depends_on`：ES 异常不应阻塞知识服务启动。知识服务先起、ES 后起也没关系——补偿任务会把差异补齐，且检索在 ES 不可用时自动降级 pgvector。

### 4.3 模板补字段与存量清理

- `medical_chunks_template.json` 追加 `content_hash: keyword`、`updated_at: date`；对已有 `medical_chunk_v1` 用 `PUT /medical_chunk_v1/_mapping` 追加（无需 reindex）。`source_page: keyword(index:false)` 属可选，改类型需 reindex，放 P1。
- **切换前清理样例数据**：当前索引 141 条里有 2 条 `sample-*` 样例文档（`sample-hypertension-diet-001`、`sample-diabetes-monitor-001`）。切到 ES 召回前必须 `POST medical_chunk_write/_delete_by_query {"query":{"prefix":{"chunk_id":"sample-"}},"refresh":true}`；同时把 `verify-es.js` 里样例断言改为「临时写入 → 断言 → 清理」，避免验收脚本把样例留在召回索引里。

## 5. 代码改动清单

| 文件 | 动作 |
|---|---|
| `medical-ai-knowledge-service/.../rag/HybridSearchEngine.java` | 新增接口 |
| `.../rag/HybridSearchService.java` | `implements HybridSearchEngine`、`name()`，其余不动 |
| `.../rag/EsHybridSearchService.java` | 新增（双路查询、归一化、融合、回查、降级） |
| `.../rag/EsKnowledgeRetriever.java` | 新增（`retriever=es`） |
| `.../rag/es/EsSearchClient.java`、`RestEsSearchClient.java` | 新增（`RestClient` 封装 `_search`，含超时与错误处理） |
| `.../config/EsProperties.java` | 新增 `medical.rag.es.*`（嵌套 `sync`） |
| `.../rag/es/EsIndexService.java`、`EsSyncService.java`、`ChunkIndexEvent.java` | 新增（写路径同步与补偿） |
| `.../service/DocumentService.java`、`ChunkService.java`、`knowledge/VectorizationService.java` | 注入 `ApplicationEventPublisher`，在各写路径事务内发事件 |
| `.../mapper/RagEligibleChunkMapper.java` | 新增 `selectEligibleByIds` |
| `.../controller/RagDebugController.java`、`vo/RagSearchHitVO.java` | 注入 `HybridSearchEngine`；VO 加 `retriever`、`rawLexicalScore` |
| `.../controller/RagEsAdminController.java` | 新增 reindex / sync-status（ADMIN） |
| `application.yml`、Nacos `medical-qa-knowledge-service.yaml` | 增 `medical.rag.es` 段；`retriever: ${RAG_RETRIEVER:pgvector}`（上线前保持 pgvector，默认值不改） |
| `src/test/resources/application-test.yml` | 保持 `retriever: pgvector`，测试不依赖真实 ES |
| 新增单测 | `EsHybridSearchServiceTest`、`EsQueryBuilderTest`、`EsSyncServiceTest`、`EsKnowledgeRetrieverTest`（Stub `EsSearchClient`，覆盖融合/阈值/回查丢弃/单路降级/两路降级/请求 JSON 断言） |
| `D:/medical-qa/deploy/docker/docker-compose.yml` | knowledge 服务加 `ES_URL: http://elasticsearch:9200`，`RAG_RETRIEVER: ${RAG_RETRIEVER:-pgvector}` |
| `D:/medical-qa/deploy/docker/.env` / `.env.example` | 增 `RAG_RETRIEVER=pgvector`（切换时改 es） |
| `D:/medical-qa/scripts/es/medical_chunks_template.json`、`es-init.js` | 模板补 `content_hash` / `updated_at` |
| `D:/medical-qa/scripts/verify-es.js` | 样例断言改为临时写入 + 清理 |
| 新增 `D:/medical-qa/scripts/verify-es-rag.js` | ES 召回专项验收（见第 7 节） |
| `D:/medical-qa/config/deploy.json`、`docs/elasticsearch-kibana.md`、`README.md`、工作日志 | 同步描述与验收数 |

## 6. 配置项（`medical.rag.es.*`）

```yaml
medical:
  rag:
    retriever: ${RAG_RETRIEVER:pgvector}   # pgvector | es | mock
    es:
      base-url: ${ES_URL:http://127.0.0.1:9200}
      index-read-alias: medical_chunk_read
      index-write-alias: medical_chunk_write
      connect-timeout-ms: 300
      read-timeout-ms: 800
      top-k-multiplier: 4
      num-candidates: 100
      fields: [chunk_title^3, document_title^2, section_path^2, content^1]
      fusion: weighted            # weighted | rrf（预留）
      fallback: pgvector          # pgvector | none
      verify-eligible: true       # PG 白名单回查
      sync:
        enabled: true
        compensate-cron: "0 */5 * * * *"
```

## 7. 验收（`verify-es-rag.js`，目标 20+ 项）

1. ES/Kibana/知识服务 healthy；`es-init` 的模板含 `content_hash`/`updated_at`。
2. 以 ADMIN 身份经网关调 `GET /api/v1/knowledge/rag/search?question=...`，返回 `retriever=es`，Top1 命中「限盐」相关切片（与 pgvector 结果对照，Top3 重叠 ≥ 2）。
3. 关键词题（`二甲双胍 肾功能`、`司美格鲁肽`）与语义题（`盐每天吃多少`）各 1 题，`lexicalScore` / `vectorScore` 均在 [0,1]。
4. 合规：临时创建一条未发布/已下线文档（含向量），确认其不进 ES 召回；再验证「ES 里人为保留副本但 PG 已下线」时回查闸门丢弃（直接往 ES 写一条不存在的 chunk_id 验证）。
5. 降级：`docker stop medical-qa-es` 后同一问题仍能召回（`retriever` 日志降级 pgvector、答案非空）；重启后恢复。
6. 同步：发布新文档带向量 → 数秒内（`refresh=wait_for`）ES 可搜；下线/删除 → 搜索不再命中；补偿任务可修复「PG 有、ES 无」（手工删除 ES 文档后等一轮补偿或调接口）。
7. 端到端：`POST /api/v1/ai/chat` 返回 `refs ≥ 1`，引用来源来自 ES 回查后的 PG 行；`verify-gateway-auth.js`（44）、`verify-deployment.js`（38）、知识服务单测回归全绿。
8. 输出 pgvector 与 ES 的同题延迟（各 20 次 P50/P95）作对照记录。

## 8. 分期实施

| 阶段 | 内容 | 落地结果 |
|---|---|---|
| P0 检索切换 | `HybridSearchEngine` 抽象、`EsSearchClient`、`EsHybridSearchService`（含回查与降级）、`EsKnowledgeRetriever`、单测、配置与 compose 变量、`verify-es-rag.js` 检索部分 | 可在不切流量的前提下用排查接口对照两引擎 |
| P1 同步自动化 | 模板补字段、`EsIndexService`/`EsSyncService`、事件触发点、定时补偿、`/es/reindex`、`verify-es-rag.js` 同步与降级部分 | `.env` 改 `RAG_RETRIEVER=es`，重启 knowledge，进入 ES 召回 |
| P2 融合优化（可选） | 清理样例后做 RRF 标定、`effective_date` 过滤对齐、`verify-es.js` 样例隔离、延迟对比报告 | 视命中质量与延迟决定是否启用 RRF |

## 9. 风险与回退

| 风险 | 处置 |
|---|---|
| ES 副本滞后导致「该搜到的没搜到」 | 写路径 `refresh=wait_for` 同步刷新；5 分钟补偿；ES 不可用降级 PG |
| ES 副本滞后导致「不该被搜到的被搜到」 | 白名单回查闸门（PG 为准）+ 检索侧 filter 双重过滤 |
| BM25 归一化与 pg_trgm 分数量纲不同导致阈值漂移 | 先保持 `minScore` 与权重不变，用验收脚本做 Top3 对照；不达标再调 `saturate` 或放宽 `min-score` |
| 样例数据污染召回 | 切换前必清 `sample-*`；`verify-es.js` 改临时写入 |
| 配置切错/ES 挂 | 仅需改回 `RAG_RETRIEVER=pgvector` 重启 knowledge（分钟级回退），代码与表结构零改动 |
| 内存压力 | ES/Kibana 已按 1.5G/1.75G 限制；本次仅新增 Java 侧 RestClient（无新依赖、无新容器） |

## 10. 需要确认的 3 个决策点

1. **融合方式**：v1 用「两路 ES 查询 + Java 加权融合（沿用 0.45/0.55 与 minScore 0.12）」以保命中行为与现网可比；还是直接上 ES 原生 RRF？（建议前者，RRF 放 P2 做对照实验）
2. **同步范围**：P1 是否一次性做齐「事件 + 定时补偿 + 重建接口」，还是先只上事件同步、补偿先用现成 `scripts/es-import.js --from-db` 手工兜底？
3. **默认开关**：交付后默认值保持 `RAG_RETRIEVER=pgvector`（验收通过后手动改 `.env` 切 es），还是直接默认 `es`？（建议前者，便于灰度与回退）

> 决策结果（2026-12-25）：三点均按建议实施——① v1 = 两路 ES 查询 + Java 加权融合（0.45/0.55，`minScore` 0.12），RRF 留 P2；② P1 一次做齐事件同步 + 定时补偿 + 重建接口；③ 代码与配置默认值保持 `pgvector`，`.env` 在验收通过后已切 `RAG_RETRIEVER=es`（回退只需改回并重启 knowledge）。

## 11. 实施结果（2026-12-25）

### 11.1 交付内容

| 类别 | 文件 | 说明 |
|---|---|---|
| 检索抽象 | `rag/HybridSearchEngine.java`、`rag/HybridSearchService.java`、`rag/EsHybridSearchService.java`、`rag/EsKnowledgeRetriever.java` | `EsHybridSearchService` 为 `@Primary + @ConditionalOnProperty(retriever=es)`；`HybridSearchService` 常驻作降级实现 |
| ES 访问 | `rag/es/EsClient.java`、`rag/es/RestEsClient.java`、`rag/es/EsHit.java`、`rag/es/EsQueryBuilder.java` | Spring 6 `RestClient`，零新增 Maven 依赖；检索/写入两个客户端（不同读超时） |
| 索引同步 | `rag/es/EsIndexService.java`、`rag/es/EsSyncService.java`、`rag/es/ChunkIndexEvent.java`、`mapper/EsSyncMapper.java` | 文档级刷新、全量重建、差异补偿、事件监听、定时补偿 |
| 管理接口 | `controller/RagEsAdminController.java`（`/rag/es/sync-status`、`/compensate`、`/reindex`）、`RagDebugController`（注入 `HybridSearchEngine`，VO 增 `retriever`） | 状态/补偿需 ADMIN 或 REVIEWER，重建/手动补偿仅 ADMIN，重建写审计 `ES_REINDEX` |
| 事件触发点 | `DocumentService`（update/publish→REFRESH，delete/offline/驳回→DELETE）、`ChunkService`（update/changeStatus→REFRESH）、`VectorizationService.backfill`（按涉及文档 REFRESH） | `@TransactionalEventListener(AFTER_COMMIT, fallbackExecution=true)`，失败只记日志 |
| 模板/脚本 | `scripts/es/medical_chunks_template.json`（补 `content_hash`、`source_page`）、`es-init.js`（存量索引 `PUT _mapping` 增量补字段 + 断言）、`es-import.js --from-db`（补选两列） | 样例 `sample-*` 已清理，索引只含真实库 139 条合规切片 |
| 配置 | `application.yml` 与 `nacos-config/medical-qa-knowledge-service.yaml` 的 `medical.rag.es.*`；compose 增加 `ES_URL` / `ES_SYNC_ENABLED`；`.env` `RAG_RETRIEVER=es` | 关键项：`base-url`、`index-read-alias`、`index-write-alias`、`pipeline`、`connect-timeout-ms=300`、`read-timeout-ms=800`、`write-read-timeout-ms=5000`、`num-candidates=100`、`fields`、`fallback=pgvector`、`sync.enabled`、`sync.compensate-cron=0 */5 * * * *` |
| 验收 | `scripts/verify-es-rag.js`（32 项） | 覆盖双路召回/归一/回查闸门/事件同步/定时补偿/延迟/降级恢复 |
| 单测 | `EsQueryBuilderTest`(4)、`EsHybridSearchServiceTest`(15)、`EsIndexServiceTest`(10)、`EsSyncServiceTest`(11) | knowledge 模块合计 59 项全绿 |

### 11.2 实机验收结果（2026-12-25）

- `node scripts/verify-es-rag.js`：**32 PASS / 0 FAIL**；`verify-es.js` 32/32、`verify-gateway-auth.js` 44/0、`verify-deployment.js` 38/0、`verify-phase4.js` 16/0、`verify-minio.js` 13/0、`Docker健康检查.bat` 13/13 healthy。
- 召回：语义题「高血压患者每天盐摄入量应该控制在多少」Top3 = `0.8317(1/0.6939) | 0.8016(0.8745/0.7421) | 0.7041(0.674/0.7287)`，`retriever=es`；关键词题「二甲双胍 肾功能」「司美格鲁肽」均命中；延迟 P50=30ms / P95=36ms。
- 合规闸门：直写 ES 的数字假副本（`900000000000000001`）与 `sample-verify-rag-001` 均被 `v_rag_eligible_chunks` 回查丢弃，不进入问答上下文。
- 同步：发布+回填后 ES 自动出现 3 条；下线后自动清 0 条；`POST /es/reindex` 实测 `indexed=139, ~887ms`；手动补偿实测「缺失 1 条 → 补写 72 条（1 个文档），多余 1 条 → 删除 1 条」，二次补偿幂等 `0/0`。
- 定时补偿真实触发：`verify-minio.js` 用 SQL 直删测试文档绕过事件，ES 残留 2 条；02:35:00 cron 自动执行「多余 2 条 → 删除 2 条」，ES 回到 139。
- 降级：`docker stop medical-qa-es` 后自动回退 pgvector 且问答正常，重启后恢复 `retriever=es` 与 139 条数据。
- 端到端：`POST /api/v1/ai/chat` 返回 `refs=3`（引用来自回查后的 PG 行）。

### 11.3 实施期问题与修复

| 问题 | 根因 | 修复 |
|---|---|---|
| `_delete_by_query` 返回 400 `Unknown key for VALUE_BOOLEAN in [refresh]` | ES 8 不接受 body 里的 `refresh` | `?refresh=true` 放到 URL 查询参数 |
| bulk 报 `Invalid UTF-8 start byte 0xb2` | `RestClient` 发 `String` 时按容器默认字符集（GBK）编码中文 | 显式发送 UTF-8 `byte[]` 并设 `application/x-ndjson;charset=UTF-8` |
| bulk 响应读取报 content type `application/octet-stream` 无法转 String | ES `_bulk` 响应类型非 JSON | 统一按 `byte[]` 读取后 UTF-8 解码 |
| 补偿首次调用报错且 `lastUpserted=0`（`verify-es-rag.js` 唯一失败项） | 检索与写入共用 800ms 读超时，`bulk?refresh=wait_for` 及 `delete_by_query?refresh=true` 的响应常超过 800ms；异常中断导致后续文档与多余副本清理未完成、指标未记录，重试时缺失切片已补回故显示 0 | 新增 `write-read-timeout-ms=5000` 与写入专用 `RestClient`；`compensate()` 改为按文档隔离失败（记录 `failed`、继续其余文档与多余副本清理，`lastResult=PARTIAL: n 个文档补写失败`，失败文档留待下次补偿） |
| `verify-minio.js` 清理后 ES 多 2 条 | 该脚本用 SQL 直删文档，绕过业务事件 | 属预期行为，由定时补偿兜底（已实测自动清理） |

> P2 待办（未做）：RRF 标定对照、`effective_date` 过期实时过滤精度对齐、pgvector 与 ES 延迟系统化对照报告。

---

## 12. 后续接入：医疗数据采集服务自动写入 ES（2026-12-25）

第八阶段新增的数据采集后台服务直接复用本方案的写路径同步，未新增任何 ES 专用代码：

- 采集条目入库（`CollectorIngestService.ingest`）→ 自动审核发布 → 发布 `ChunkIndexEvent.refresh(documentId)`（`@TransactionalEventListener(AFTER_COMMIT)`）→ `EsSyncService` 刷新该文档切片。
- 采集编排随后调用 `VectorizationService.backfill(false, null)` 回填向量，回填完成再次按涉及文档发布 `ChunkIndexEvent.refresh`，ES 副本 `content_hash` 与向量同步变脏刷新。
- 实机结果：采集 22 篇 / 88 切片后 ES 由 139 → **227 = PG 227**；`verify-es-rag.js` 复跑 32/32（含补偿幂等、P50=23ms、停 ES 降级与恢复），`verify-collector.js` 29/29（3 题检索 Top1 命中采集文档、`/ai/chat` references 3 条含痛风条目、投稿箱新增→ES 命中 0.7481→下线删除后清理并恢复 227=227）。
- 复跑 `verify-minio.js`（13/13）时该脚本用 SQL 直删测试文档绕过事件，清理后 ES 残留 2 条，调用一次 `POST /api/v1/knowledge/rag/es/compensate` 即 `lastDeleted=2` 回到 227，验证了补偿兜底链路。
- 设计、配置与验收详见 `docs/data-collector.md`。
