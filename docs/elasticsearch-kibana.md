# Elasticsearch 8.17 + Kibana 8.17（IK 中文分词 + 医疗词典 + 导入管道）

> 第六阶段新增：在原有 PostgreSQL(pgvector) 之外增加 **Elasticsearch 检索副本 + Kibana 可视化**。
> 定位：**PostgreSQL 仍是唯一数据真源与合规判定来源**，ES 是可随时重建的查询副本——只收 `v_rag_eligible_chunks`（已审核、已发布、未过期）的切片与 512 维 embedding。
> 端口：ES `http://localhost:9200`，Kibana `http://localhost:5601`。验收：`node scripts\verify-es.js`（32 项，索引/导入/Kibana）、`node scripts\verify-es-rag.js`（32 项，ES 作为 RAG 召回引擎：双路召回/回查闸门/事件与补偿同步/降级）。
> 召回切换：第七阶段（2026-12-25）RAG 召回归到 ES——详见 `docs/es-rag-retriever-plan.md`；`.env` 的 `RAG_RETRIEVER=es` 控制开关（`pgvector` 一键回退），ES 故障自动降级回 PG。

---

## 1. 容器与资源（Docker 常驻 13 个 + 2 个一次性任务）

| 服务 | 镜像 | 端口 | 内存上限 | 说明 |
|---|---|---|---|---|
| `elasticsearch` | 本地构建 `medical-qa-es:8.17.0`（`deploy/docker/es/Dockerfile`） | 9200 | 1536 MB（堆 `-Xms512m -Xmx512m`） | ES 8.17.0 单节点 `discovery.type=single-node`；内置 **analysis-ik 8.17.0** 插件与医疗词典 `deploy/docker/es/dict/medical.dic`（63 个药名/病名/术语，如 司美格鲁肽、2型糖尿病、二甲双胍）；数据落 `es-data` 卷 |
| `kibana` | `docker.elastic.co/kibana/kibana:8.17.0`（与 ES 同版本） | 5601 | 1792 MB | 关闭登录（`XPACK_SECURITY_ENABLED=false`，与 ES 关闭安全认证配套）；**界面为简体中文**（`I18N_LOCALE=zh-CN`，镜像自带官方翻译，入口脚本映射为 `--i18n.locale`）；Data View 由 `es-init` 自动创建，打开即进 Discover |
| `es-init` | `node:22-alpine` | — | — | 一次性任务：等 ES 与 Kibana 健康后执行 `scripts/es-init.js`，**幂等**创建/更新管道、模板、索引别名与 Data View，正常为 `Exited (0)` |

- 本机实测占用：ES ≈ **1.1 GiB**（1.5 GiB 上限的 74%），Kibana ≈ **0.54 GiB**（1.75 GiB 上限的 30%），合计约 **1.65 GiB**；部署后 WSL 容器总计约 5.8 GiB / 14 GiB 上限，主机仍有余量。
- ES 镜像构建时从 `https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-8.17.0.zip` 安装插件；**升级 ES 版本必须同步改 `ES_VERSION` / `ES_IK_VERSION` / Kibana 标签三处**，否则 IK 报版本不匹配。
- IK 8.17 的配置文件读取路径是 `/usr/share/elasticsearch/config/analysis-ik/IKAnalyzer.cfg.xml`（启动日志 `[Dict Loading] .../config/analysis-ik/dict/medical.dic` 可确认），扩展词典路径相对该目录；`ext_dict` 指向 `dict/medical.dic`。
- `.env` 可调项：`PORT_ES`、`PORT_KIBANA`、`ES_VERSION`、`ES_IK_VERSION`、`ES_JAVA_OPTS`、`ES_MEM_LIMIT`、`KIBANA_MEM_LIMIT`、`KIBANA_I18N_LOCALE`（默认 `zh-CN`，Kibana 界面简体中文；改 `en` 后 `docker compose up -d kibana` 即回英文，无需改镜像）。

> ⚠ 单节点 + `xpack.security.enabled=false` 仅用于本机/内网演示；生产需开启 TLS/账号（或置于内网且不映射宿主机端口）、设置 `number_of_replicas>=1` 的多节点集群。

---

## 2. 三个核心对象（es-init 自动创建）

| 对象 | 名称 | 作用 |
|---|---|---|
| Ingest pipeline | `medical_chunk_pipeline` | 导入时逐条清洗：文本 `trim`、空值出库、`review_status/status` 统一大写、三个日期标准化为 `yyyy-MM-dd`、写入 `indexed_at`；**`content` 缺失直接抛错**（Bulk 该条失败并回传原因） |
| Index template | `medical_chunks_template`（`index_patterns: medical_chunk_v*`，priority 200） | 新建索引自动套用：1 分片 0 副本、字段 mapping（IK 分词、dense_vector 512 维 cosine + HNSW、合规过滤字段、`search_all` 聚合检索字段） |
| 索引与别名 | 物理索引 `medical_chunk_v1`；**读别名 `medical_chunk_read`**、**写别名 `medical_chunk_write`**（`is_write_index=true`）；Kibana Data View `medical_chunk_read`（**不设时间字段**，Discover 默认展示全部合规切片） | 导入只写 `medical_chunk_write`，检索只读 `medical_chunk_read`；后续换映射可新建 `medical_chunk_v2` 再切别名，不停机 |

验证：`docker compose logs es-init` 应输出 `PASS=9 FAIL=0`；改 `scripts/es/*.json` 后手动重跑 `docker compose run --rm es-init` 或宿主机 `node scripts\init-es.js` 即可刷新（幂等，不动已有数据）。

### 2.1 文档字段（与 `v_rag_eligible_chunks` / `KnowledgeCandidate` 对齐）

| 字段 | 类型 | 检索用途 |
|---|---|---|
| `chunk_id`（= `_id`）、`document_id` | keyword | 精确过滤、幂等覆盖、关联回 PostgreSQL |
| `chunk_index`、`token_count`、`category_id` | integer / long | 排序与分类过滤 |
| `chunk_title`、`document_title`、`section_path` | text（`ik_max_word` 索引 / `ik_smart` 检索）+ `.raw` keyword | 加权全文检索；`copy_to: search_all` |
| `content` | text（`ik_max_word` / `ik_smart`） | 正文全文检索；`copy_to: search_all` |
| `search_all` | text（IK） | 单字段混合检索（标题+章节+正文） |
| `review_status`、`status` | keyword | 合规过滤（只应出现 `APPROVED` / `PUBLISHED`） |
| `publish_date`、`effective_date`、`expire_date` | date | 有效期过滤 |
| `source`、`publisher`、`source_url`、`version` | keyword | 来源展示/过滤（`source_url` 不建索引） |
| `embedding` | `dense_vector` dims=512，similarity=cosine，HNSW(m=16, ef_construction=100) | kNN 语义检索（对齐 BGE `bge-small-zh-v1.5`） |
| `indexed_at` | date | 导入时间（仅用于排序/排查；Data View 不按它做时间过滤） |

---

## 3. 导入（导入即搜）

命令均在 `D:\medical-qa` 下执行；写入 `medical_chunk_write` 并带 `pipeline=medical_chunk_pipeline&refresh=wait_for`，返回即命中。

```bat
:: ① 从 PostgreSQL 白名单视图导入真实知识库（含 512 维向量，幂等覆盖；当前 139 条）
node scripts\es-import.js --from-db

:: ② 导入 NDJSON 样例（scripts\es\sample-import.ndjson，2 条带真实向量）
node scripts\es-import.js --file scripts\es\sample-import.ndjson

:: ③ 导入自己的 NDJSON，缺少 embedding 时用本地 BGE 语义模型补算 512 维
node scripts\es-import.js --file D:\data\my-chunks.ndjson --embed

:: ④ 也兼容标准 _bulk NDJSON（首行为 {"index":{...}} 动作行），直接投递
node scripts\es-import.js --file D:\data\bulk.ndjson
```

**NDJSON 导入模板**（每行一个文档，UTF-8、无 BOM；最少只需 `chunk_id` + `content`）：

```json
{"chunk_id":"sample-hypertension-diet-001","document_id":"sample-doc-hypertension","chunk_index":0,"chunk_title":"高血压患者的饮食管理","document_title":"高血压健康管理科普手册（样例）","section_path":"第三章 生活方式干预 > 3.2 饮食管理","content":"高血压患者应坚持低盐饮食，每日食盐摄入量建议不超过 5 克……","category_id":100,"review_status":"APPROVED","status":"PUBLISHED","token_count":74,"publish_date":"2026-01-15","expire_date":"2030-12-31"}
```

- 字段名必须落在模板 mapping 内；未带 `embedding` 且未加 `--embed` 时文档仍可被关键词检索，但不参与 kNN。
- 也可直接调用 ES API：`POST http://localhost:9200/medical_chunk_write/_bulk?pipeline=medical_chunk_pipeline&refresh=wait_for`，请求体为 `{"index":{"_id":"..."}}` + 文档 的 NDJSON。

---

## 4. 检索命中示例

**关键词 + 合规过滤（标题加权 / 单字段）**

```json
POST http://localhost:9200/medical_chunk_read/_search
{
  "size": 3,
  "query": {
    "bool": {
      "must": [{ "multi_match": { "query": "高血压 限盐", "fields": ["chunk_title^3", "document_title^2", "section_path^2", "content"] } }],
      "filter": [{ "term": { "review_status": "APPROVED" } }, { "term": { "status": "PUBLISHED" } }]
    }
  }
}
```

**向量 kNN（语义检索，带合规过滤）**

```json
POST http://localhost:9200/medical_chunk_read/_search
{
  "size": 3,
  "knn": {
    "field": "embedding",
    "query_vector": [/* 512 维，由 8090 /v1/embeddings 生成 */],
    "k": 3,
    "num_candidates": 50,
    "filter": { "bool": { "must": [{ "term": { "review_status": "APPROVED" } }, { "term": { "status": "PUBLISHED" } }] } }
  }
}
```

**混合检索（BM25 + kNN，ES 8.17 原生 RRF）**：同一请求同时给 `query` 与 `knn`，加 `"rank": { "rrf": {} }` 即可把两路结果融合（后续接入 `RagRetrievalService` 时可直接使用）。

实测（2026-12-25，导入 139 条真实切片 + 2 条样例后）：
- 关键词：`hypertension blood pressure` → 44 条命中（Top 为《高血压健康管理科普手册》）；中文 `限盐` → 7 条命中（IK 分词生效）。
- 分词：`二甲双胍联合司美格鲁肽治疗2型糖尿病` → 词典词 `二甲双胍 / 司美格鲁肽 / 2型糖尿病` 均整体成词；英文自动小写切分。
- kNN：`高血压患者每天盐摄入量应该控制在多少` → Top1 `sample-hypertension-diet-001`（cosine 0.907），真实切片 Top 为《全国高血压日宣传要点》限盐段落（0.871）。

Kibana：打开 `http://localhost:5601` → Discover → 选择 Data View `medical_chunk_read`，直接看到全部合规切片（当前 492 条：原有知识 139 + 数据采集 353 = 基础语料 88 + 扩展语料 265）并可按字段检索（`chunk_title:高血压`、`review_status:APPROVED` 等）。

> 注意：该 Data View 故意**不设时间字段**。若沿用 `indexed_at`，Discover 默认时间范围为「最近 15 分钟」，而导入时间固定在写入那一刻，过一会再打开就会显示「未找到结果」；不设时间字段后默认展示全部文档，不受写入时间影响。`es-init` 重跑时会自动把旧视图的时间字段清空。

---

## 5. 运维与重建

```bat
cd /d D:\medical-qa\deploy\docker
docker compose ps                                   :: 13 个常驻容器 healthy + nacos-init/es-init Exited(0)
docker compose logs -f --tail=100 medical-qa-es     :: ES 日志
docker compose logs medical-qa-es-init              :: 初始化结果（PASS=9 FAIL=0）
docker compose logs -f --tail=100 medical-qa-kibana :: Kibana 日志

:: 改了 pipeline / 模板 / 词典后
docker compose run --rm es-init                     :: 幂等刷新管道与模板（索引与 Data View 已存在则保留）

:: 修改了医疗词典：改 deploy\docker\es\dict\medical.dic 后重建镜像与容器
docker compose build elasticsearch
docker compose up -d --force-recreate elasticsearch

:: 全量重建索引（不动 PostgreSQL）
curl -X DELETE http://localhost:9200/medical_chunk_v1
node scripts\es-init.js
node scripts\es-import.js --from-db
```

- 验收：`node scripts\verify-es.js` — 32 项：容器 healthy、es-init 成功、版本 8.17.0、单节点集群、IK 插件、词典词/英文切分、pipeline/模板/索引/读写别名/mapping、管道清洗与必填校验、样例导入、关键词命中、合规过滤一致、kNN 命中、真实库导入与 PG 数量一致、英文/中文/多字段检索命中、Kibana available 与版本一致、Data View、Kibana 页面、样例数据已从索引清理、索引只含真实库合规切片。
- 与主链路的关系（第七阶段起）：`knowledge-service` 的 `RagRetrievalService` 通过 `EsKnowledgeRetriever` 走 **ES 双路召回（BM25 + kNN）→ Java 加权融合（0.45/0.55，minScore 0.12）→ PG 白名单回查**（`RAG_RETRIEVER=es`；Dubbo `KnowledgeRetrievalDubboService` 不变）；ES 不可用自动回退 PostgreSQL pgvector 召回。写路径（文档发布/下线/删除/切片修改/向量回填）通过 `afterCommit` 事件同步 ES，另有每 5 分钟定时补偿与 ADMIN 全量重建接口 `POST /api/v1/knowledge/rag/es/reindex`、状态查询 `GET .../rag/es/sync-status`。
- 数据一致性：ES 是检索副本，不在 ES 里直接改业务状态；PG 为唯一真源。事件同步失败只记日志（`lastResult=FAIL: ...`），由定时补偿按 `chunk_id + content_hash` 差异修复（补写缺失/变脏、删除多余数字副本；样例/外部文档不自动删除，召回时被白名单回查丢弃）。`es-import.js --from-db` 仍可用于初始化或手工兜底。
- 采集服务自动接入（第八阶段）：医疗数据采集后台服务（`docs/data-collector.md`）入库并自动发布的文档会立即触发向量化回填，随后同样经 `ChunkIndexEvent` 事件自动写入 ES（当前索引 492 条 = PG 492 条）；验收脚本 `node scripts\verify-collector.js`（29 项），其中 3 道采集知识题 Top1 命中且 `retriever=es`。
