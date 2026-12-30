# 医疗健康知识问答系统 · 链路测试案例与百万级 QPS 压力评估报告

> 测试时间：2026-12-25（17:00 ~ 19:10 GMT+8）  
> 测试对象：`D:/medical-qa` Docker 全栈（13 容器），经网关 `8088` 的真实链路  
> 压测脚本：`D:/medical-qa/scripts/benchmark-qps.js`（可复跑）  
> 原始数据：`D:/medical-qa/reports/benchmark-20261225110423.{json,md}`（读链路 6 档）、`benchmark-20261225110510.{json,md}`（问答）、`benchmark-20261225110621.{json,md}`（高并发拐点）

---

## 1. 测试环境与服务拓扑

| 项目 | 配置 |
|---|---|
| 宿主机 | Windows，16 逻辑核，Docker Desktop（WSL2 后端） |
| 网关 | `medical-qa-gateway` 8088，Spring Cloud Gateway，JWT 鉴权 + 白名单 |
| 业务服务 | `admin-service` 8081 / `mini-service` 8082 / `knowledge-service` 8083（JVM `-Xms192m -Xmx384m`） |
| 检索链路 | `RAG_RETRIEVER=es`，ES 8.17.0（堆 1.5G）+ IK 医疗词典，别名 `medical_chunk_read` / `medical_chunk_write` |
| 向量服务 | `medical-qa-embedding`，Python 单进程，`BAAI/bge-small-zh-v1.5`，512 维，HNSW cosine |
| 数据存储 | PostgreSQL 15 + pgvector、Redis 7、MinIO、Nacos |
| 数据量 | 文档 101 篇、切片 492（PG=ES=492），采集语料 90 篇 353 切片 |
| 连接配置 | knowledge Hikari `maximum-pool-size=8`；ES `connect/read=300/800ms`、`write=5000ms` |

核心链路：
- **公开搜索**：`GET /api/v1/knowledge/public/search`（免登录，网关 → knowledge → PG 分页）
- **RAG 双路召回**：`GET /api/v1/knowledge/rag/search`（Bearer，网关 → knowledge → embedding 向量化 → ES BM25+kNN → PG 白名单回查）
- **管理端知识库分页**：`GET /api/v1/knowledge/document/page`（Bearer，网关 → knowledge → PG）
- **端到端问答**：`POST /api/v1/ai/chat`（免登录，网关 → mini → Dubbo → knowledge 召回 → 回答生成 → 写会话）

---

## 2. 链路功能测试案例（已执行，含真实结果）

### 案例 A：知识库文档上传 → 审核 → 发布 → 切片 → 向量化 → ES 同步 → 下线清理

| 项 | 内容 |
|---|---|
| 脚本 | `node scripts/verify-es-rag.js` |
| 前置 | `RAG_RETRIEVER=es`，ES/PG 一致（492） |
| 步骤 | 上传测试文档 → 审核 `APPROVED` → 发布 → 校验切片/哈希/章节上下文 → 向量化回填 → ES 可搜 → `/ai/chat` 引用 → 下线删除 → 校验 ES/PG 一致 |
| 结果 | **32 PASS / 0 FAIL**；ES 召回延迟 10 次采样 **P50=25ms、P95=28ms、min=24ms、max=28ms**；清理后 ES=PG=492 |

### 案例 B：ES 故障降级与定时补偿

| 项 | 内容 |
|---|---|
| 步骤 | 人为删除 ES 中一条真实切片 → 触发补偿 → 重复补偿验幂等 → 停止 ES 验证问答降级 → 重启 ES 验证恢复 |
| 结果 | 补偿补写 **72** 条、删除多余副本 **1** 条（896ms），二次补偿 0/0；ES 停止后 `/rag/search` 自动回退 pgvector 命中 3 条；ES 重启后恢复 `es` 召回、Top1=0.8746，索引数据保持 492 |

### 案例 C：采集入库与人工/定时双发布模式

| 项 | 内容 |
|---|---|
| 脚本 | `node scripts/verify-collector.js` |
| 步骤 | 全源采集 → 幂等重复采集 → 校验审核/发布/标签/版本/审计 → 向量化与 ES 同步 → 投稿箱增改删全链路 → 未知源错误隔离 |
| 结果 | **29 PASS / 0 FAIL**；`catalog-diseases-a` 已停用（OFF），全源 fetched=79、skipped=79、inserted=0、failed=0；检索痛风/二甲双胍/脑卒中 Top1 命中（0.8922 / 0.8886 / 0.8573），`/ai/chat` 引用 3 条 |

### 案例 D：部署、网关权限与前端联调

| 脚本 | 结果 | 说明 |
|---|---|---|
| `verify-deployment.js` | **38 PASS / 0 FAIL** | 13 容器 healthy，端口隔离、数据目录、产物齐全 |
| `verify-gateway-auth.js` | **44 PASS / 0 FAIL** | 白名单/角色权限/后端端口不对外暴露 |
| `verify-miniprogram.js` | **27 PASS / 3 FAIL** | 后端 1~24 项（公开搜索、详情、AI 问答引用）全通过；3 个 FAIL（01/29/30）均属本地 **H5 Vite dev 预览服务 5174 未启动**，与后端链路无关 |

---

## 3. QPS 阶梯压测结果（真实实测）

压测方式：单进程 Node `fetch` 保持固定并发，每档持续 8s（高并发拐点 6s），请求超时 15s，查询词在 12~14 条真实问题间轮换，避免单键缓存失真；成功后仅统计 `HTTP 200 && code 200`。

### 3.1 读链路 2 → 128 并发（8s/档）

| 接口 | 并发 | QPS | P50 | P95 | P99 | 错误率 |
|---|---:|---:|---:|---:|---:|---:|
| 公开搜索 | 2 → 8 → 16 → 32 → 64 → 128 | 320 → 1413 → 1794 → 2023 → 2056 → **2127** | 5.7 → 58.4ms | 7.3 → 83.3ms | 8.9 → 116.6ms | 0% |
| ES 双路 RAG | 2 → 8 → 16 → 32 → 64 → 128 | 110 → 262 → 264 → 315 → 339 → **351** | 17 → 367.5ms | 24 → 440.5ms | 29.3 → 477.9ms | 0% |
| 管理端分页 | 2 → 8 → 16 → 32 → 64 → 128 | 245 → 993 → 1477 → 1660 → 1747 → **1756** | 7.6 → 68.6ms | 11.4 → 107.9ms | 14.7 → 136.9ms | 0% |

### 3.2 高并发拐点 128 → 256 → 512（6s/档）

| 接口 | 并发 | QPS | P50 | P95 | P99 | 错误率 |
|---|---:|---:|---:|---:|---:|---:|
| 公开搜索 | 128 → 256 → 512 | 1942 → **2173** → 2061 | 61 → 245ms | 98 → 295ms | 157 → 457ms | 0% |
| ES 双路 RAG | 128 → 256 → 512 | 355 → 371 → **406** | 370 → 1479ms | 436 → 1668ms | 476 → **1845ms** | 0% |
| 管理端分页 | 128 → 256 → 512 | **1821** → 1815 → 1758 | 67 → 288ms | 100 → 351ms | 124 → 537ms | 0% |

### 3.3 端到端 AI 问答（并发 2 → 32，8s/档）

| 并发 | QPS | P50 | P95 | P99 | 错误率 |
|---:|---:|---:|---:|---:|---:|
| 2 | 63.5 | 31.3ms | 39.8ms | 67ms | 0% |
| 8 | 199.3 | 40.2ms | 52.6ms | 67.4ms | 0% |
| 16 | 262.5 | 61.1ms | 87.8ms | 102.9ms | 0% |
| 32 | **270.9** | 122.8ms | 157.7ms | 187.8ms | 0% |

> 说明：`/ai/chat` 当前为本地回答生成（单次约几十毫秒），压测会写入 `qa_session` / `qa_message` 历史记录；若接入外部大模型，吞吐将由模型推理决定，需单独立项压测。

### 3.4 容器 CPU 峰值（单位：%，16 核折算 1600%）

| 链路 / 并发 | gateway | knowledge | mini | es | embedding |
|---|---:|---:|---:|---:|---:|
| 公开搜索 / 128 | 211 | 264 | — | 16 | 0.3 |
| 管理端分页 / 128 | 213 | **738** | — | 4 | 28 |
| ES 双路 RAG / 128 | 62 | 226 | — | **413** | **102** |
| ES 双路 RAG / 512 | 63 | 220 | — | **342** | **101** |
| AI 问答 / 32 | 56 | 182 | — | **418** | **98** |

---

## 4. 瓶颈定位与「百万级 QPS」可行性结论

### 4.1 实测瓶颈排序

1. **Embedding 向量化服务（最重瓶颈）**：Python 单进程在 RAG/问答压测下稳定 **100%~103% CPU（吃满 1 核）**，无批处理、无缓存，单次 query 向量化成为双路召回的固定成本。
2. **ES 双路查询（BM25 + 512 维 HNSW kNN）**：占 **3.4~4.2 核**，单节点 1.5G 堆、492 切片时即限制 RAG 在 **~350~406 QPS**；512 并发下 P99 已飙到 **1.85s**（超过 500ms 交互 SLA）。
3. **knowledge 分页接口 CPU 异常偏高**：`document/page` 仅做分页却吃到 **7.3~7.5 核**，瓶颈在应用侧（序列化 / 分页统计 / 关联查询），限制在 **~1,800 QPS**。
4. **Gateway + knowledge 应用线程/序列化**：公开搜索在 ~2,100 QPS 饱和，网关约 2 核、knowledge 约 3 核；Hikari pool=8 与 `-Xmx384m` 使单实例扩展上限有限。
5. **写链路与会话存储**：`/ai/chat` 每请求写会话/消息，PG 连接与锁会随并发上升，且当前未做读写分离。

### 4.2 结论：当前系统无法承受百万级 QPS

| 指标 | 实测单机上限 | 百万 QPS 缺口 |
|---|---:|---:|
| 端到端问答 | ~271 QPS | **约 3,690×** |
| ES 双路 RAG | ~406 QPS（P99 已 1.85s） | **约 2,460×** |
| 管理端分页 | ~1,821 QPS | **约 549×** |
| 公开搜索 | ~2,173 QPS | **约 460×** |

按混合业务（RAG 召回为主、留 30% 余量、N+1）粗略推算：`1,000,000 / (350 × 0.7) ≈ 4,082` 个同等规格应用节点；但**有状态服务才是决定因素**——embedding 需上万实例、ES 需数百至数千数据节点、PG 单主无法承载，显然不能靠简单横向复制达到。**必须做架构级改造（缓存、批量推理、读写分离、分片、限流降级），百万级 QPS 应作为分阶段目标而非当前单机指标。**

---

## 5. 解决方案（分阶段可执行）

### P0：立即优化（目标：RAG 10×、问答 5×，投入小、不改架构）

| 措施 | 具体做法 | 预期收益 |
|---|---|---|
| Query 向量缓存 | Redis 缓存 `sha256(query) → 512 维向量`（TTL 10~30min），命中跳过 embedding；上线前用真实问题集预热 | 热点问题跳过 100% 向量推理，embedding CPU 从 100% 降至接近 0 |
| 语义/结果缓存 | 对高频标准问法缓存 `question → TopK 召回结果`（TTL 1~5min），PG 版本/文档变更时按 `ChunkIndexEvent` 失效 | RAG QPS 提升 3~10×，P99 回到 50~150ms |
| 热点知识本地缓存 | Caffeine 缓存公开搜索热门关键词与分类树（ knowledge JVM 内，容量 64~128MB） | 公开搜索 QPS 提升 2~3× |
| 连接池与 JVM | Hikari `maximum-pool-size` 8 → 16~32（按 PG `max_connections` 核算）；knowledge JVM `-Xmx384m` → 1~2G；Gateway 线程池与 Tomcat max-threads 对齐 | 消除连接池排队与频繁 GC |
| 分页接口优化 | 排查 `document/page` 单请求 CPU 消耗：避免 N+1 查询、关闭大字段返回、优化 count 查询、加联合索引、Jackson 序列化复用 | knowledge CPU 由 ~7.4 核显著下降，分页 QPS 翻倍以上 |
| 限流与过载保护 | Gateway 对 `/ai/chat`、`/knowledge/rag/search` 按 IP/用户令牌桶限流；ES/embedding 超时快速失败并降级 pgvector | 高负载下保核心可用，避免雪崩 |

### P1：百倍扩展（目标：数万 QPS，容灾 + 水平扩容）

- **Embedding 服务化**：FastAPI + 批处理队列（`batch=32/64`）+ ONNX Runtime / TensorRT，多副本 + GPU 节点；支持 `POST /v1/embeddings` 批量向量化，吞吐按 10~30× 提升。
- **ES 集群化**：3 主节点 + 独立数据/协调节点；索引按科室或文档 ID 路由分片（如 6~12 primary、1~2 replica），`knn` 的 `num_candidates` 与 `ef_search` 按延迟 SLA 调优；读走 `medical_chunk_read` 只读副本组，写走 `medical_chunk_write` 独立索引并异步刷新。
- **PG 读写分离 + 分库分表**：主库承担采集/审核/发布，只读副本承担检索白名单与公开分页；按 `document_id` 哈希分表切片；引入 PgBouncer 连接池。
- **无状态服务容器化多副本**：gateway / knowledge / mini 通过 K8s Deployment + HPA（CPU 60% 或 QPS 指标扩缩），Dubbo Consumer 负载均衡；会话写入改为异步消息队列（Kafka/RabbitMQ）削峰。
- **多级缓存**：CDN（静态公开知识）→ Redis 集群（向量/召回结果/热点文档）→ JVM 本地缓存，配合布隆过滤器防穿透、随机 TTL 防雪崩。
- **压测体系**：从单机 Node 升级到分布式 k6 / JMeter / Locust 压测集群，模拟真实用户分布、网络延迟与读写混合比，持续跑 30~60min 稳定性与故障注入（Chaos）。

### P2：百万级 QPS 架构（目标：1,000,000 QPS，需专门容量工程）

1. **流量分层与入口扩容**：多可用区 Anycast + L4/L7 负载均衡集群，网关无状态水平扩展至数十~数百实例；按租户/地域就近接入。
2. **缓存优先架构**：热点问答走边缘缓存 + Redis 集群（分片数百节点，目标缓存命中率 ≥95%）；仅 5% 回源到检索链路，回源压力降至 5 万 QPS，工程上才可行。
3. **向量检索专用化**：Milvus / Qdrant / OpenSearch kNN 专用集群，HNSW 分片 + 内存索引 + GPU 加速，配合向量量化（PQ/SQ8）降内存 4~8×；ES 仅承担 BM25 词法召回或迁至统一引擎。
4. **异步化与 CQRS**：写链路（采集、审核、切片、向量化、索引）完全异步化（Kafka + Flink/Spark 流式处理），在线查询链路只读物化视图/搜索索引。
5. **大模型推理层独立扩容**：若接入外部/私有 LLM，走推理网关（vLLM/TGI + 动态批处理 + 连续批处理 + 模型并行）+ 令牌桶限流 + 流式输出，按实际 token/s 容量单独测算。
6. **弹性与韧性**：多区域多活、单元化部署、故障自动摘除、全链路压测常态化、SLO 分级（核心搜索 P99 < 200ms、问答 P99 < 1s、可用性 99.95%）。
7. **容量测算示例**（假设 95% 缓存命中、回源 5 万 QPS、单检索节点 400 QPS）：检索层约 125 节点 + N+1/冗余 ≈ 180 节点；网关层按 2,000 QPS/实例 ≈ 500~700 实例；Redis 集群按单分片 10 万 QPS ≈ 数十分片 + 副本；最终以全链路压测实测调优，不以理论值直接上线。

---

## 6. 复跑命令与产出物

```bash
cd D:/medical-qa
# 链路功能验收
node scripts/verify-es-rag.js        # 32/32
node scripts/verify-collector.js     # 29/29
node scripts/verify-deployment.js    # 38/38
node scripts/verify-gateway-auth.js  # 44/44

# 压测（read 三接口 6 档，8s/档）
node scripts/benchmark-qps.js --steps=2,8,16,32,64,128 --duration=8
# 高并发拐点
node scripts/benchmark-qps.js --steps=128,256,512 --duration=6
# 端到端问答
node scripts/benchmark-qps.js --suite=full --only=ai_chat --steps=2,8,16,32 --duration=8
```

产出物：`scripts/benchmark-qps.js`、`reports/benchmark-*.{json,md}`、`reports/benchmark-latest.{json,md}`、本报告 `docs/performance-load-test-report.md`。

> 压测注记：① 压测期间发现用同步 `docker stats` 采样会阻塞压测客户端事件循环、制造 ~2.2s 假性 P99 尖刺，脚本已改为异步采样（`execFile`），本报告数据均为修复后结果；② `/ai/chat` 压测会写入历史会话，生产环境复跑建议使用独立测试账号或压测标记并定期清理。

---

## 7. 优化实施与复测对比（2026-12-25 晚）

### 7.1 已落地代码与配置改动

| 类别 | 改动 | 文件 |
|---|---|---|
| 向量缓存 | 新增 `QueryVectorCache`：Redis 缓存 `question(SHA256) → 512 维向量`（Base64 FloatBuffer，TTL 1800s），`EsHybridSearchService` 与 `HybridSearchService` 均接入；Redis 异常自动降级实时向量化，支持 `RAG_QUERY_VECTOR_CACHE_ENABLED` 开关 | `rag/QueryVectorCache.java`、`rag/EsHybridSearchService.java`、`rag/HybridSearchService.java`、`config/RagProperties.java` |
| 管理端热路径 | 新增 `CategoryNameCache`（本地 60s 字典缓存，分类增删改主动失效），`DocumentService.page()` 每页省一次 `selectBatchIds`；`DocumentService.detail()` 标签查询由逐条 `selectById` 改为 `selectBatchIds` | `service/CategoryNameCache.java`、`service/DocumentService.java`、`service/CategoryService.java` |
| 分类树 N+1 | `CategoryService.tree()` 由每分类一次 `count` 改为一次按 `category_id` 分组统计 | `service/CategoryService.java` |
| 公开搜索下推 | `PublicKnowledgeService.search()` 由「一次拉取最多 1000 条全字段切片到内存过滤+分页」改为 SQL `COUNT` + `LEFT(content,200)` + `LIMIT/OFFSET` + 分类类型子查询下推 | `mapper/RagEligibleChunkMapper.java`、`service/PublicKnowledgeService.java` |
| 配置 | knowledge Hikari `8 → 24`（对照实验 24 优于 8）；JVM `-Xms256m -Xmx512m`（对照 512m 优于 1024m）；新增缓存配置三处同步 | `application.yml`、`nacos-config/...yaml`、`docker-compose.yml`、`.env` / `.env.example` |
| 单测 | 新增 `QueryVectorCacheTest`(5)、`CategoryNameCacheTest`(1)，全模块单测 0 失败 | `src/test/...` |

### 7.2 优化前后实测对比（相同 6s/档压测，0 错误）

| 接口 / 并发 | 优化前 QPS / P99 | 优化后 QPS / P99 | 变化 |
|---|---|---|---|
| `rag/search` 16 | 263.5 / 80.6ms | 327.8 / 98.8ms | **QPS +24%**，embedding CPU 100% → 0.2% |
| `rag/search` 64 | 338.9 / 227.3ms | 468.7 / 472.2ms | **QPS +38%** |
| `rag/search` 128 | 351.4 / 477.9ms | 511.8 / 4076.9ms | **QPS +46%**，但高并发尾延迟劣化（见下） |
| `ai/chat` 32 | 270.9 / 187.8ms | 325.5 / 171.3ms | **QPS +20%**，P99 降低 |
| `document/page` 128 | 1614~1756 / 107.9~136.9ms | 1771.2 / 138.9ms | 吞吐小幅提升（单机波动 ±15% 内） |
| `public/search` 128 | 1794~1942 / 116.6~157.3ms | 1886 / 155.7ms | 吞吐持平、SQL 分页具备大数据量可扩展性 |

### 7.3 回归与残余瓶颈

- 回归：`verify-es-rag.js` **32/32**、`verify-collector.js` **29/29**、`verify-deployment.js` **38/38**、`verify-gateway-auth.js` **44/44**、`verify-miniprogram.js` 后端 27/30（3 个 H5 dev 预览失败与后端无关）；Redis 缓存键实测生成 21 个。
- **新瓶颈转移**：向量缓存消除了 embedding 串行阻塞（CPU 100% → 0.2%），请求更集中地打到 ES，ES CPU 由 ~340% 升至 **~790%**；128 并发下 RAG P99 出现 4.08s 长尾。下一步应对召回结果做短 TTL 缓存（按 `ChunkIndexEvent` 失效）并给 ES 查询加并发保护/降低 `num_candidates`，把高并发尾延迟压回 500ms 内。
- 管理端分页 knowledge CPU 仍约 760~820%（单位请求开销主要来自框架反射、SQL 构造与对象序列化），单机波动较大；后续按 P1 方案拆分只读副本 + 缓存热点查询，或引入编译期 SQL 映射替代频繁构造 `LambdaQueryWrapper`。

---

## 8. 第二轮优化：num_candidates 调整 + 召回结果缓存（2026-12-25 20:10）

### 8.1 已落地改动

| 项 | 改动 |
|---|---|
| ① `num_candidates` | 100 → **50**（`EsProperties` 默认值 + 三处 yml 同步）；`EsQueryBuilder.knnBody` 保留 `Math.max(k, numCandidates)` 兜底 |
| ② 召回结果缓存 | 新增 `rag/RecallResultCache.java`：Redis key `medical:recall:v1:<version>:<sha256(question\|topK\|numCandidates)>`，TTL 60s，命中直接返回 `List<HybridHit>` 不访问 ES；`EsSyncService` 在文档刷新/删除成功、补偿有补写/删除、全量重建后 `INCR medical:recall:ver` 使旧 key 失效；Redis 异常自动降级直查 ES |
| 配置 | `RagProperties` 增 `recall-cache-enabled/ttl-seconds`，三处 yml 与 compose/.env 透传 `RAG_RECALL_CACHE_ENABLED`、`RAG_RECALL_CACHE_TTL_SECONDS` |
| 单测 | 新增 `RecallResultCacheTest`(7)、`EsHybridSearchCacheTest`(1)，全模块单测 0 失败 |

### 8.2 召回率对照（492 切片 leave-one-out，同库同时刻）

| 查询模式 | num_candidates=100 | num_candidates=50 | 差异 |
|---|---|---|---|
| 正文全文 @1 / @20 / MRR | 93.3% / 100% / 0.9456 | 93.3% / 100% / 0.9456 | 无差异 |
| 切片小标题 @1 / @5 / @20 / MRR | 81.5% / 87.8% / 96.7% / 0.8475 | 81.3% / 87.8% / 96.7% / 0.8465 | @1 -0.2pp（仅 1 条切片排名差 1 位） |
| 文档标题+小标题 @1 / @5 / @20 / MRR | 67.1% / 88.2% / 95.3% / 0.7695 | 67.1% / 88.2% / 95.3% / 0.7695 | 无差异 |

结论：`num_candidates=50` 召回几乎无损（最大 0.2pp），保留 50。报告：`reports/dual-recall-20261225-201030.{txt,json}`（50）与 `...-201115.*`（100）。

### 8.3 压测对照（6s/档，0 错误）

**召回缓存开启（12 条真实问题轮换，热点场景）**

| 接口 / 并发 | 优化前（向量缓存，num=100） | 本轮（召回缓存 + num=50） | 变化 |
|---|---|---|---|
| `rag/search` 16 | 327.8 QPS / P99 98.8ms / ES 782% | **1367.8 QPS / P99 31.5ms / ES 1.6%** | QPS ×4.2，P99 -68%，ES CPU -99% |
| `rag/search` 64 | 468.7 / 472.2ms / ES 821% | **2154.8 / 54.6ms / ES 1.5%** | QPS ×4.6 |
| `rag/search` 128 | 511.8 / 4076.9ms / ES 793% | **2502.3 / 88.6ms / ES 3.4%** | QPS ×4.9，**P99 由 4.08s 降至 88.6ms** |
| `ai/chat` 32 | 325.5 / 171.3ms / ES 500% | **499.3 / 97.6ms / ES 1.9%** | QPS +53%，P99 -43% |

**冷态（显式关闭召回缓存，全部回源 ES，验证未命中路径）**

| 并发 | num=100 冷态（上一轮） | num=50 冷态（本轮） |
|---|---|---|
| 16 | 327.8 QPS / P99 98.8ms / ES 782% | **456.5 / 93ms / ES 475%** |
| 64 | 468.7 / 472.2ms / ES 821% | **577.0 / 872.1ms / ES 539%** |
| 128 | 511.8 / 4076.9ms / ES 793% | **623.0 / 2655ms / ES 571%** |

冷态下 `num_candidates=50` 同样使 ES CPU 降低约 30~40%、吞吐提升 39~50%，但 128 并发冷查询 P99 仍 2.66s，说明 **③ 应用侧 ES 并发保护 / ES 线程池队列调优仍有价值**（按约定待确认后再加）。

### 8.4 回归与观测
- `verify-es-rag.js` 32/32、`verify-collector.js` 29/29、`verify-miniprogram.js` 后端 27/30（3 个 H5 dev 预览失败与后端无关）。
- Redis 观测：`medical:recall:v1:*` 13 个键、`medical:recall:ver=9`（测试文档发布/下线已验证版本号递增与旧键失效）。
- 新 jar MD5 `cc8e8897b4b8c76bec9837d6da841c86`，已同步 `D:/medical-qa/app/` 并重建镜像；Nacos 4/4 发布一致。
