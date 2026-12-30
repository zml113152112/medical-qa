# 医疗数据采集后台服务（自动采集 → 入库 → 向量化 → ES 可搜）

> 第八阶段新增能力：后台服务自动从内置语料、本地投稿箱、外部 HTTP JSON 接口采集医疗疾病/用药/检查/健康问答内容，写入知识库并自动审核发布、向量化、同步 Elasticsearch，使新内容无需人工录入即可被 RAG 检索命中。
>
> 代码位置：`medical-ai/medical-ai-knowledge-service/src/main/java/com/medical/collector/`、`com/medical/config/MedicalCollectorProperties.java`、`com/medical/config/CollectorScheduler.java`、`com/medical/controller/CollectorController.java`；内置语料 `src/main/resources/collector/medical-catalog.json`；验收脚本 `D:\medical-qa\scripts\verify-collector.js`。

## 1. 目标与定位

- **自动化**：定时任务（默认每小时整点）与管理接口共用同一条采集编排链路，新增内容自动进入知识库并发布。
- **可搜索**：采集入库后立即触发向量化回填（`VectorizationService.backfill(false, null)`），新切片生成 512 维向量并由写路径事件同步到 ES（`ChunkIndexEvent.refresh` + `EsSyncService`），立即可被 `EsRetriever` 双路召回命中，仍受 PG 白名单回查闸门与免责声明约束。
- **合规**：所有采集条目统一追加免责声明、保留来源/发布机构/原文链接、记录版本快照与审核记录，操作人固定 `collector`。
- **可插拔**：数据源按 `medical.collector.sources[].type` 装配，新增来源只需实现 `CollectorSource` 接口。

## 2. 总体架构

```
CollectorScheduler(@Scheduled cron) ─┐
CollectorController POST /run ───────┴─► CollectorService.run(source, limit)
                                           │  互斥锁 running（同一时刻仅一次）
                                           │  限流 max-items-per-run / limit（上限 500）
                                           ├─► CollectorSource.collect(config, props)
                                           │      ├─ BuiltinCatalogSource (catalog，classpath JSON)
                                           │      ├─ InboxDirectorySource (inbox，本地目录 .txt/.md)
                                           │      └─ HttpJsonSource (http，外部 JSON 接口)
                                           ├─► 逐条 CollectorIngestService.ingest()（单条独立事务）
                                           │      清洗→长度校验→免责声明→去重→建文档→切片→版本→审核→标签→审计→发布事件
                                           ├─► VectorizationService.backfill(false, null)（新切片回填向量）
                                           │      └─ backfill 并发中 → vectorizeDeferred=true，交定时回填补齐
                                           └─► 汇总 CollectorRunResultVO / 更新 lastResult，写 COLLECTOR_RUN 审计
```

失败隔离：单条入库异常只计入 `failed` 并继续同批其他条目；单个数据源采集异常记为源级 `error` 并继续其他数据源；源级错误与条目失败均为 0 才 `OK`，有产出且有失败为 `PARTIAL`，无任何入库/跳过且全部失败为 `FAIL: <原因>`。
参数类错误（`medical.collector.enabled=false`、未知/未启用数据源、已有任务在执行）直接抛业务错误，**不污染** `lastResult`。

## 3. 三类数据源

### 3.1 内置医学科普语料（`type: catalog`，默认启用）

- 基础语料：`classpath:collector/medical-catalog.json`，共 22 篇：疾病 12（高血压、2 型糖尿病、冠心病、脑卒中、慢阻肺、哮喘、胃食管反流与消化性溃疡、痛风、甲减、慢性肾脏病、缺铁性贫血、骨质疏松）、用药 3（二甲双胍、阿司匹林、他汀）、检查 3（血常规、血糖相关、血脂四项）、健康问答 4（发热家庭处理、流感疫苗、抗菌药物、健康生活方式），入库 88 切片。
- 扩展语料（2025-12-25 新增，5 个 catalog 源，共 68 篇 265 切片）：
  - `catalog-diseases-a.json`（源 `catalog-diseases-a`，11 篇 44 切片，**当前已停用**，开关 `COLLECTOR_CATALOG_DISEASES_A_ENABLED=false`；已入库切片保留可搜）：心衰、房颤、血脂异常、社区获得性肺炎、肺结核、睡眠呼吸暂停、过敏性鼻炎、幽门螺杆菌与慢性胃炎、脂肪肝、胆囊结石、肠易激与便秘；
  - `catalog-diseases-b.json`（源 `catalog-diseases-b`，13 篇 52 切片）：甲亢、甲状腺结节、肥胖症、偏头痛、帕金森病、阿尔茨海默病、癫痫、失眠、抑郁症、焦虑障碍、类风湿关节炎、荨麻疹与过敏性休克、骨关节炎；
  - `catalog-drugs.json`（源 `catalog-drugs`，14 篇 50 切片）：氨氯地平/CCB、沙坦与普利类、β 受体阻滞剂、胰岛素、列净类、对乙酰氨基酚与布洛芬、PPI、阿莫西林与头孢、左氧氟沙星、硝酸甘油、吸入制剂、华法林与利伐沙班、甲巯咪唑、钙与维生素 D；
  - `catalog-exams.json`（源 `catalog-exams`，14 篇 55 切片）：尿常规、肝功能、肾功能、甲功、心电图/Holter、胸片与低剂量 CT、腹部超声、胃镜与肠镜、骨密度、肺功能、肌钙蛋白、乙肝两对半、肿瘤标志物、家庭血压监测；
  - `catalog-prevention.json`（源 `catalog-prevention`，16 篇 64 切片）：成人疫苗、HPV 与宫颈癌筛查、儿童发热与热性惊厥、手足口与水痘、儿童腹泻、孕期保健与 GDM、心肺复苏与 AED、海姆立克、中暑与热射病、一氧化碳中毒、烧烫伤与止血、狂犬病暴露处置、戒烟限酒、体检筛查清单、老年跌倒与多重用药、近视防控。
  - 合计：**6 个 catalog 源 / 90 篇 / 353 切片**（另有 inbox、external-json 两个源）；每篇 3~4 个「一、二、三」章节，正文 320~550 字，均带 `source`（依据指南/共识要点整理）与 `publisher`、`publishDate`。
- 字段：`id/title/categoryCode/tags/source/publisher/sourceUrl/publishDate/content`；正文含「一、二、」章节标题，入库后按章节切片（每篇 3~4 片）。
- 缺省：`sourceUrl` 缺省 `collector://catalog/{id}`；缺 `title/content` 跳过；资源缺失或缺少 `items` 数组按源级失败处理。

### 3.2 本地投稿箱（`type: inbox`，默认启用）

- 目录：`medical.collector.sources[dir]`，默认 `./data/collector/inbox`；Docker 下挂载 `D:\medical-qa\data\collector\inbox → /app/data/collector/inbox`。
- 文件：UTF-8 编码的 `.txt` / `.md`（`README` 等无扩展名文件不会被采集）；正文前可写元信息行，中英文冒号均可：

```
标题：痛风急性发作的家庭处理
来源机构：社区健康教育中心
来源：采集链路验证
分类编码：DISEASE
标签：痛风, 高尿酸血症、饮食管理
发布日期：2025-12-25
原文链接：https://example.org/gout
```

- 识别键：`标题 / 来源机构 / 来源 / 发布机构 / 分类编码 / 分类 / 标签 / 发布日期 / 原文链接 / 来源链接`；标签按 `[,，;；、\s]+` 拆分。
- 缺省：缺标题用文件名、缺分类回落 `category-code`（默认 `ARTICLE`）、缺来源“本地投稿箱”、缺链接 `collector://inbox/{fileName}`；空正文/解析失败跳过并 warn；目录不存在返回空列表（不视为失败）。

### 3.3 外部 JSON 接口（`type: http`，默认关闭）

- 以 `java.net.http.HttpClient` GET 拉取（`connect/request timeout = http-timeout-ms`，默认 5000ms，不跟随重定向，UA `MedicalQA-Collector/1.0`）。
- 数组位置用 `items-path`（点号路径，默认 `items`；响应根即数组时自动使用根）；字段映射 `id/title/content/category/source/publisher/sourceUrl/publishDate/tags` 均可配。
- 缺省：缺 `title/content` 跳过，缺 `id` 用 `row-{index}`，缺分类回落 `category-code`，缺来源 `HTTP 采集源：{name}`，缺链接 `collector://http/{name}/{externalId}`。
- 非 2xx、缺少数组或未配置 `url` 抛 `IllegalStateException` 记为源级失败（不影响其他源）。
- 开启方式：`medical.collector.sources[external-json].enabled=true` 并填 `url` + 字段映射（环境变量 `COLLECTOR_HTTP_ENABLED` / `COLLECTOR_HTTP_URL`）。

## 4. 入库与发布流程（`CollectorIngestService.ingest`，单条独立事务）

1. 校验标题/正文非空 → `DocumentParseService.clean` 清洗 → 正文字数 `>= 30`（免责声明追加前校验）。
2. 追加免责声明（若正文未包含）：`medical.collector.disclaimer`，默认「【说明】本内容为面向公众的健康科普整理，不构成个体化诊断或用药建议；如有不适请及时就医。」。
3. 幂等去重：先按 `source_url` 再按 `title` 查 `medical_document`，命中直接返回跳过（`skipped=true`，不重复建文档/切片/标签/审计）。
4. 分类解析：`categoryCode` → `ARTICLE` → `OTHER` → 空。
5. 建文档：`version=v1.0`、`publishDate`（缺省今天）、`effectiveDate=今天`、`expireDate=null`、`createdBy/updatedBy=collector`。
6. 切片：复用 `DocumentParseService.rebuildChunks` 按章节切分，回写 `chunk_count` 与 `parse_status=PARSED`；切不出切片视为入库失败并回滚。
7. 审核与发布：`auto-publish=true`（默认）直接 `APPROVED + PUBLISHED`，写 `medical_document_review`（`action=APPROVE、result=APPROVED、reviewer=collector`，意见「数据采集自动审核通过（来源：xxx）」），并发布 `ChunkIndexEvent.refresh(documentId)`；`auto-publish=false` 落 `PENDING + DRAFT`，审核记录 `SUBMIT/PENDING`，不发 ES 事件。
8. 版本快照：`medical_document_version`（`contentSnapshot`=含免责声明正文、`fileHash=sha256`、`chunkCount`、`isCurrent=true`、`changeNote=数据采集入库（来源：xxx）`）。
9. 标签：拆词后自动建 `medical_tag`（不存在时生成 `tagCode=COLLECT_<sha256(tagName)前12位大写>`）并绑定 `medical_document_tag`。
10. 审计：`auditService.record("COLLECTOR_INGEST", "DOCUMENT", docId, "数据采集入库：{title}，来源={sourceName}，切片={n}，标签={t}，自动发布={bool}")`；每次采集运行另写 `COLLECTOR_RUN`（`COLLECTOR`，summary 含 fetched/inserted/skipped/failed/chunks/published/vectorized/result/耗时）。
11. 事务：以上任一步骤抛异常整个条目回滚，由编排层记为 `failed`。

## 5. 管理接口（经网关 8088，Bearer 令牌）

| 方法 | 路径 | 角色 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/knowledge/collector/status` | ADMIN / REVIEWER | 采集开关/自动发布/cron/操作人/单次上限/数据源清单、`running`、`collectedDocuments`（`created_by=collector` 文档数）、最近一次运行全部指标（`last*`）与分源结果 `lastSources` |
| POST | `/api/v1/knowledge/collector/run` | ADMIN | 触发一次采集；body 可空或 `{"source":"inbox","limit":10,"autoPublish":true}`（`autoPublish` 可选，缺省取 `auto-publish`）；`source` 不存在/未启用返回 1001 业务错误，并发冲突返回业务错误；返回 `CollectorRunResultVO`（`source/result/fetched/inserted/skipped/failed/chunks/published/vectorized/vectorizeFailed/vectorizeDeferred/vectorizeMessage/durationMs/finishTime/sources`） |

网关白名单不放行 `/api/v1/knowledge/collector/**`，匿名访问返回 401。

## 6. 配置项（`medical.collector.*`）

| 配置 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `enabled` | `COLLECTOR_ENABLED` | `true` | 采集总开关；关闭时定时任务跳过、接口拒绝 |
| `auto-publish` | `COLLECTOR_AUTO_PUBLISH` | `true` | 手动触发采集入库后是否自动审核发布；`false` 落待审核草稿（当前部署为 `false`） |
| `scheduled-auto-publish` | `COLLECTOR_SCHEDULED_AUTO_PUBLISH` | `true` | 定时采集是否自动审核发布；`true` 时定时任务忽略 `auto-publish=false` 直接发布（当前部署为 `true`） |
| `cron` | `COLLECTOR_CRON` | `0 0 * * * *` | 定时采集表达式 |
| `run-on-startup` | `COLLECTOR_RUN_ON_STARTUP` | `false` | 应用就绪后是否立即跑一次 |
| `operator` | — | `collector` | 采集数据统一操作人（创建/审核/发布/审计） |
| `max-items-per-run` | `COLLECTOR_MAX_ITEMS` | `50` | 单次最多入库条数（接口 `limit` 上限 500） |
| `trigger-vectorization` | — | `true` | 有新入库时立即触发一次向量化回填 |
| `http-timeout-ms` | — | `5000` | HTTP 数据源连接/请求超时 |
| `disclaimer` | — | 见 §4 | 采集正文统一追加的免责声明 |
| `sources[]` | `COLLECTOR_CATALOG_DISEASES_A_ENABLED` / `COLLECTOR_INBOX_ENABLED` / `COLLECTOR_INBOX_DIR` / `COLLECTOR_HTTP_*` | 见 `application.yml` | 数据源：`name/type/enabled/resource/dir/category-code/url/items-path/各字段映射`；`catalog-diseases-a` 默认 `false`（停用后续采集，不改已入库数据），改 `.env` 后重建 knowledge 容器生效 |

配置同时维护在开发仓库 `application.yml`、部署目录 `nacos-config/medical-qa-knowledge-service.yaml`、`deploy/docker/docker-compose.yml`（environment 与 volume）、`.env` / `.env.example`；测试 profile `application-test.yml` 固定 `medical.collector.enabled=false`。

## 7. 调度与运行策略

- `CollectorScheduler` 仅在 `medical.collector.enabled=true` 且 `medical.rag.retriever != mock` 时装配；`@Scheduled(cron="${medical.collector.cron:0 0 * * * *}")`，`ApplicationReadyEvent` 且 `run-on-startup=true` 时补跑一次。
- 同一时刻只允许一个采集任务（`AtomicBoolean`），冲突直接拒绝并提示稍后重试。
- 采集后向量化若遇到 `VectorizationService.backfill` 并发（`VECTORIZATION_RUNNING`），置 `vectorizeDeferred=true` 并保留消息，由 5 分钟定时回填补齐，不视为采集失败。
- ES 同步完全复用第七阶段机制：写路径 `ChunkIndexEvent` 事件 + 5 分钟定时补偿，采集侧无需直写 ES。

## 8. 当前部署模式：定时自动发布 + 手动触发人工把关（2026-12-25 起）

`.env` 当前配置：`COLLECTOR_AUTO_PUBLISH=false`、`COLLECTOR_SCHEDULED_AUTO_PUBLISH=true`（已重建 knowledge 容器生效，`GET /collector/status` 返回 `autoPublish=false, scheduledAutoPublish=true`）。

| 触发方式 | 生效配置 | 入库结果 | 是否写 ES / 可检索 |
| --- | --- | --- | --- |
| 定时任务（cron `0 0 * * * *`）与 `run-on-startup` | `scheduled-auto-publish=true`（默认） | 自动审核通过并发布（`APPROVED + PUBLISHED`，审核记录 `APPROVE/collector`，`publish_by=collector`） | 是，事件同步 + 向量回填后立即可搜，无需等审核 |
| 手动接口 `POST /collector/run` 不传 `autoPublish` | `auto-publish=false` | 落待审核草稿（`PENDING + DRAFT`，审核记录 `SUBMIT/PENDING`） | 否，白名单不可见、检索不到 |
| 手动接口显式传 `autoPublish:true` | 请求体覆盖 | 与定时任务一致，直接发布 | 是 |
| 手动接口显式传 `autoPublish:false` | 请求体覆盖 | 待审核草稿 | 否 |

- **定时自动发布**：`CollectorService.scheduledRun()` 在 `scheduled-auto-publish=true` 时以 `autoPublish=true` 调用编排，忽略 `auto-publish=false`；`run-on-startup` 走同一入口。如需定时也人工把关，把 `.env` 的 `COLLECTOR_SCHEDULED_AUTO_PUBLISH` 设为 `false`。
- **手动触发默认人工把关**：`auto-publish=false` 时投稿箱/内置语料新条目落 `PENDING + DRAFT`（`publish_by/publish_time=null`、审核 `SUBMIT/PENDING`），ES 命中 0、总数不变；重复采集幂等。
- **AI 管理后台人工放行**：`POST /api/v1/knowledge/document/{id}/review {result:"APPROVED"}` → `POST .../publish` 后写入白名单并同步 ES（实测 ES 227 → 229，`eligibleChunkCount=2`）；草稿切片采集时已提前向量化，发布后无需再手动回填。
- 实测（2026-12-25）：投稿箱新条目 `autoPublish:true`（等价定时路径）→ `inserted=1, chunks=2, published=1, vectorized=2`，文档 `APPROVED/PUBLISHED`、`publish_by=collector`、审核 `APPROVE/APPROVED`，ES 227 → 229 可搜；下线+删除后 ES 回到 227。同一路径 `autoPublish` 缺省/`false` → `published=0`、`PENDING/DRAFT`、ES 不命中。所有测试条目与临时投稿已清理（投稿箱仅剩 `README`，`collectedDocuments=22`）。
- 历史 22 篇内置采集文档保持 `APPROVED + PUBLISHED`，ES 仍为 227 条。

如需全部恢复自动发布：`.env` 改 `COLLECTOR_AUTO_PUBLISH=true` 并 `docker compose up -d medical-qa-knowledge-service`（无代码改动）。

## 9. 验收结果（2026-12-25，`node D:\medical-qa\scripts\verify-collector.js`）

`PASS=29 FAIL=0`：

- 容器健康、管理员经网关登录、匿名访问 status/run 均 401；`status` 配置正确（`cron=0 0 * * * *`，源 `builtin-medical-catalog:catalog:on / inbox:inbox:on / external-json:http:off`）。
- 全源采集 `result=OK`、`fetched=22`；再次采集幂等 `inserted=0, skipped=22`。
- 库内：22 篇已审核已发布文档（`PARSED`、有分类、`chunk_count>0`）、88 切片且与 `chunk_count` 合计一致、`content_hash/section_path/context_meta` 缺失 0、审核记录 22（`APPROVE/APPROVED/reviewer=collector`）、标签关系 68、`COLLECTOR_INGEST` 每篇一条、向量化 88/88（512 维 `INDEXED`）。
- ES 与 PG 合规切片一致（采集后 **227 = 227**，原 139 篇/切片 + 采集 88）。
- 检索命中采集知识（均 `retriever=es`）：痛风血尿酸目标 0.8507、二甲双胍肾功能 0.8886、中风 120 识别 0.8573（Top1 均为对应采集文档）。
- 端到端 `/ai/chat` 问「痛风患者血尿酸要控制在多少？」返回 `references` 3 条且 Top1 为痛风采集文档。
- 投稿箱端到端：新增 1 篇 → `inserted=1, chunks=2, published=1, vectorized=2`、来源/分类/审核/标签（2 个）/章节切片与验证标记均正确、重复采集幂等、ES 可搜（0.7481）、下线→删除后 SQL 行消失且 ES 与 PG 恢复 227=227。
- 未知数据源返回业务错误 `code=1001`、不残留 running 锁；最终 `status.lastResult=OK`、`collectedDocuments=22`、`running=false`。

回归（采集改动后全量重跑，均 0 FAIL）：

| 脚本 | 结果 |
| --- | --- |
| `verify-collector.js` | 29 / 29 |
| `verify-es-rag.js` | 32 / 32（ES 227 = PG 227，补偿幂等 0 补写 0 删除，P50=23ms） |
| `verify-es.js` | 32 / 32 |
| `verify-gateway-auth.js` | 44 / 44 |
| `verify-deployment.js` | 38 / 38 |
| `verify-phase4.js` | 16 / 16 |
| `verify-minio.js` | 13 / 13（清理后 2 条残留由 `POST /knowledge/rag/es/compensate` 删除，ES 回到 227） |
| `mvn test`（全模块） | common 6 / dubbo 3 / admin 10（4 跳过）/ mini 23 / knowledge 88（含 CollectorService 11），共 130 项运行 0 失败 |

## 10. 风险与回退

- **合规风险**：内置语料为公开健康科普整理，所有条目带免责声明与来源标注；`auto-publish=false` 可切回“采集入库为待审核草稿 + 人工审核发布”的最小风险模式。
- **内容质量**：外部 HTTP 源默认关闭，开启前需确认来源授权与数据格式；入库前经 `DocumentParseService.clean` 与长度校验。
- **数据膨胀/重复**：`source_url` 与标题双重幂等；`max-items-per-run=50` 限制单次增量。
- **ES 一致性**：ES 仍为可重建副本，采集后靠事件同步 + 定时补偿；如遇异常可随时 `POST /api/v1/knowledge/rag/es/compensate` 或 `reindex` 修正。
- **完全回退**：`COLLECTOR_ENABLED=false` 关闭调度与接口；如需撤销已采集内容，按 `created_by='collector'` 定位文档后走正常下线/删除接口（会同步清理 ES 并保留审计）。

## 11. 语料扩容（2025-12-25）：新增 68 篇扩展语料（知识库 33 篇/227 切片 → 101 篇/492 切片）

### 11.1 背景与原则

原有语料仅 33 篇（原始 11 篇 + 基础内置 22 篇）、227 切片，覆盖疾病 12 种、药物 3 种、检查 3 项，RAG 评测与问答覆盖面偏窄。本次新增 5 个内置 catalog 源、68 篇、265 切片，按「指南要点整理」方式编写：每篇 3~4 个章节（一、二、三、四），正文 320~550 字，字段带 `source`（注明依据的指南/共识名称）、`publisher`、`publishDate`、`sourceUrl`、`categoryCode`、`tags`；数值型结论（血压/血脂/血糖/尿酸/剂量阈值等）逐条对照现行中国指南核对（如《中国血脂管理指南（2023年）》LDL-C 分层 3.4/2.6/1.8/1.4，《中国高血压防治指南（2024年修订版）》诊室 140/90、家庭 135/85、目标 130/80）。所有条目由采集器统一追加免责声明，仅用于健康科普检索，不构成个体化诊疗建议。

### 11.2 接入与执行

- 配置：`application.yml` 与 Nacos `medical-qa-knowledge-service.yaml` 的 `medical.collector.sources` 新增 5 个 `type: catalog` 源；`config/deploy.json` 同步补充。
- 资源：`medical-ai-knowledge-service/src/main/resources/collector/catalog-{diseases-a,diseases-b,drugs,exams,prevention}.json`（打包进 jar，`unzip -l` 校验 5 个资源均在）。
- 执行：重打 jar → 同步 `D:/medical-qa/medical-ai` → `docker compose --env-file .env run --rm nacos-init`（4/4 配置回读一致，knowledge 配置 7353 字符）→ `docker compose up -d --build medical-qa-knowledge-service` → 管理员登录经网关逐源 `POST /api/v1/knowledge/collector/run {source, autoPublish:true}`。

### 11.3 结果（`collectedDocuments` 22 → 90，总文档 101）

| 源 | 拉取/入库 | 切片 | 发布 | 向量化 | 耗时 |
| --- | --- | --- | --- | --- | --- |
| `catalog-diseases-a` | 11 | 44 | 11 | 44 | 12.5s |
| `catalog-diseases-b` | 13 | 52 | 13 | 52 | 14.1s |
| `catalog-drugs` | 14 | 50 | 14 | 50 | 15.1s |
| `catalog-exams` | 14 | 55 | 14 | 55 | 15.1s |
| `catalog-prevention` | 16 | 64 | 16 | 64 | 17.1s |
| 合计 | **68** | **265** | **68** | **265** | — |

- 入库质量：ES **492 = PG 492**（139 + 88 + 265），总切片 492、向量缺失 0、哈希缺失 0；全部新文档 `APPROVED + PUBLISHED`、`created_by/publish_by/review_by=collector`，每篇 4 章节切片 + 审核 + 标签 + `COLLECTOR_INGEST` 审计。
- 检索抽查（10 题，全部 Top1 命中且 `retriever=es`）：心衰称体重 0.801、房颤阿司匹林代抗凝 0.814/0.788、LDL-C 2.1 与冠心病 0.749/0.679、类风湿晨僵 0.857、失眠 CBT-I 0.869、狗咬伤冲洗 0.844、海姆立克 0.832、无痛胃镜当天开车 0.773、二甲双胍与达格列净 0.568、幽门螺杆菌四联疗程 0.773。
- 回归：`verify-collector.js` **29/29**（清理后 ES=492=PG）；`verify-es.js` **32/32**（ES=492=PG）；knowledge 模块单测 **88/88** 通过。

### 11.4 使用与回退

- 修改/追加语料：编辑对应 JSON 后重打包部署，再 `POST /run {source:"catalog-xxx", autoPublish:true}`；`sourceUrl` 与标题双重幂等，改内容需换 `id`/`sourceUrl` 或先下线删除旧文档。
- 不想启用某批：在 `medical.collector.sources` 中把对应源 `enabled: false` 并重发 Nacos 配置；已入库内容按 `created_by='collector'` 定位后正常下线/删除（同步清理 ES）。

## 12. 语料扩容（2026-12-26）：儿童疾病与儿童用药专题 24 篇（101 篇/492 切片 → 125 篇/588 切片）

### 12.1 背景与来源

此前库内仅 3 篇涉及儿童（`catalog-prevention` 中的儿童发热与热性惊厥、手足口病与水痘、儿童腹泻与口服补液盐），16 篇药品文档无儿童专属用药条目，儿童问题召回覆盖不足。本次联网检索国家卫健委指南/诊疗方案、中华医学会儿科学分会共识、国家疾控与 FDA 安全警示等公开权威信息，整理为 24 篇专题语料（每篇 4 个章节「一、二、三、四」，正文 350~650 字，统一带来源机构、发布日期、原文链接与标签；无公开可引用链接的条目 `sourceUrl` 记为 `collector://inbox/<fileName>`），入库后由采集器统一追加免责声明，仅作健康科普检索、不构成个体化诊疗建议：

- **儿童疾病 13 篇**：肺炎支原体肺炎（2023 版指南）、支气管哮喘（2020 版指南解读）、川崎病、百日咳、猩红热、流行性腮腺炎、麻疹、缺铁性贫血、维生素 D 缺乏性佝偻病、特应性皮炎（湿疹）、急性中耳炎、过敏性鼻炎、新生儿黄疸（2025 年版指南）。分类 `DISEASE_RESPIRATORY` / `DISEASE_OTHER`。
- **儿童用药 11 篇**：退热药（对乙酰氨基酚/布洛芬）、感冒咳嗽药（复方感冒药、可待因、右美沙芬、蜂蜜）、抗生素合理使用（按体重足疗程、四环素 8 岁/喹诺酮 18 岁限制）、奥司他韦（48 小时窗口）、哮喘吸入用药（ICS/沙丁胺醇/储雾罐、孟鲁司特 FDA 2020 黑框警告）、抗组胺药与鼻喷激素、湿疹外用药（弱效激素、他克莫司、指尖单位）、腹泻用药（ORS III、补锌、蒙脱石散、益生菌）、铁剂与维生素 D、便秘用药（乳果糖、聚乙二醇 4000）、儿童用药安全清单（阿司匹林/安乃近/尼美舒利/可待因等）。分类 `DRUG`。

### 12.2 接入与执行

- 语料文件：`D:/medical-qa/data/collector/corpus/pediatric-2026-12-26.json`（仓库副本 `data/collector/corpus/`）。
- 转换脚本：`node scripts/import-pediatric-inbox.js` 校验必填字段与 `fileName` 唯一后，按 `InboxDirectorySource` 头部格式（`标题/来源机构/来源/分类编码/标签/发布日期/原文链接` + 空行 + 正文）写入 `data/collector/inbox`；`--check` 核对 inbox/archive 命中数，`--archive` 把已入库文件移至 `data/collector/archive/pediatric-2026-12-26`。
- 执行：管理员登录经网关 `POST /api/v1/knowledge/collector/run {"source":"inbox","autoPublish":true}`（投稿箱挂载 `D:/medical-qa/data/collector/inbox → /app/data/collector/inbox`）。

### 12.3 结果

- 接口返回：`code=200 result=OK fetched=24 inserted=24 skipped=0 failed=0 chunks=96 published=24 vectorized=96 vectorizeDeferred=false durationMs=27035`（`sources:[inbox: fetched 24, inserted 24, chunks 96, 880ms]`）。
- 入库质量：24 篇全部 `status=PUBLISHED`、`review_status=APPROVED`、`parse_status=PARSED`、`chunk_count=4`（合计 96 切片）、全部带向量（96/96）、每篇 1 条审核记录 + 自动建标签并绑定（24/24 篇）+ `COLLECTOR_INGEST` 审计。
- 总量核对：`medical_document` 101 → **125**、`medical_chunk` 492 → **588**、ES 读别名 `medical_chunk_read` **588**，PG = ES 一致。
- 召回抽查：`node scripts/verify-pediatric-recall.js` 经网关真实检索链路 `GET /api/v1/knowledge/rag/search` 抽查 8 题（支原体肺炎、哮喘、奥司他韦、川崎病、退热药、腹泻用药、湿疹外用药、用药安全清单），**8/8 PASS**，7 题 Top1 命中、2 题（退热药、腹泻用药）Top2 命中（Top1 为已有的 3 篇儿童预防科普）。
- 收尾：`node scripts/import-pediatric-inbox.js --archive` 已把 24 个投稿箱文件归档（inbox 仅剩 `README`，archive 24/24）。

### 12.4 使用与回退

- 追加/修订：改 `pediatric-2026-12-26.json` 后重跑 `node scripts/import-pediatric-inbox.js` 再 `POST /run {source:"inbox", autoPublish:true}`；`source_url` 与标题双重幂等，改内容需换 `sourceUrl` 或先下线删除旧文档。
- 撤下专题：按 `created_by='collector'` 且 `source_url like 'collector://inbox/ped-%'` 或标题前缀定位后走正常下线/删除接口（会同步清理 ES 并保留审计）。

## 13. 语料扩容（2026-12-26）：儿童用药补齐第二批 14 篇（125 篇/588 切片 → 139 篇/644 切片）

### 13.1 缺口盘点

对现有切片做关键词覆盖统计，以下儿童用药主题命中数为 0，判定为空白：雾化吸入用药（仅 2 条零星提及）、抗病毒药（玛巴洛沙韦/阿昔洛韦/利巴韦林）、祛痰药（氨溴索等）、热性惊厥急救药与抗癫痫药（地西泮/咪达唑仑等）、全身用糖皮质激素（泼尼松）、肾病综合征与过敏性紫癜（IgA 血管炎）用药、夜遗尿（去氨加压素）、生长激素与性早熟抑制剂（GnRHa）、ADHD 用药（哌甲酯/托莫西汀）、新生儿用药安全与维生素 K1、驱虫药（阿苯达唑）、皮肤感染外用药（脓疱疮/头癣/疥疮）、口腔与防龋用药（制霉菌素/含氟牙膏/涂氟）、近视防控药物（0.01% 阿托品）。结核、幽门螺杆菌等虽有 4/7 条命中但均为成人内容，不纳入本次儿童专题。

### 13.2 新增语料（14 篇，全部 `categoryCode=DRUG`）

| 序号 | 文件 | 主题 |
| --- | --- | --- |
| 01 | `ped-drug2-01-atomization.txt` | 儿童雾化吸入用药与家庭雾化安全（布地奈德/沙丁胺醇/异丙托溴铵/乙酰半胱氨酸；不推荐地塞米松、庆大霉素、α-糜蛋白酶、利巴韦林、静脉制剂雾化） |
| 02 | `ped-drug2-02-antiviral.txt` | 儿童抗病毒药（玛巴洛沙韦 5 岁+、≥20kg 40mg/≥80kg 80mg 单剂；阿昔洛韦水痘；利巴韦林/干扰素不推荐） |
| 03 | `ped-drug2-03-expectorant.txt` | 祛痰药与止咳药（氨溴索、乙酰半胱氨酸、氨溴特罗；可待因 18 岁以下禁用、右美沙芬 6 岁以下不推荐、2 岁以下复方感冒药不推荐） |
| 04 | `ped-drug2-04-febrile-seizure.txt` | 热性惊厥急救与抗癫痫药（家庭急救五步；地西泮直肠 0.5mg/kg 最大 10mg、咪达唑仑鼻喷/口颊 0.2mg/kg；左乙拉西坦/丙戊酸钠/奥卡西平） |
| 05 | `ped-drug2-05-systemic-steroid.txt` | 全身糖皮质激素（泼尼松肾病方案 2mg/kg/d 最大 60mg；哮喘 1～2mg/kg/d 3～5 天；不良反应与减停） |
| 06 | `ped-drug2-06-nephrotic-purpura.txt` | 肾病综合征与过敏性紫癜用药（环磷酰胺 2mg/kg/d 8～12 周累积≤168mg/kg、CNI、MMF、利妥昔单抗；紫癜支持治疗与肾炎处理） |
| 07 | `ped-drug2-07-enuresis.txt` | 夜遗尿（去氨加压素 6 岁+ 起始 0.2mg 睡前、最大 0.6mg；限水与低钠血症监测；遗尿报警器） |
| 08 | `ped-drug2-08-growth-puberty.txt` | 生长激素与性早熟抑制针（rhGH 适应证与监测；GnRHa 曲普瑞林/亮丙瑞林 3.75mg 每 4 周及停药时机） |
| 09 | `ped-drug2-09-adhd.txt` | ADHD 用药（哌甲酯缓释片 6 岁+ 起始 18mg 最大 54mg；托莫西汀 0.5→1.2mg/kg/d 最大 1.8；监测生长与情绪） |
| 10 | `ped-drug2-10-newborn-safety.txt` | 新生儿用药安全（维生素 K1 生后 6 小时内肌注 0.5～1mg；氯霉素灰婴综合征、磺胺/维生素 K3 核黄疸、四环素、喹诺酮、氨基糖苷等） |
| 11 | `ped-drug2-11-anthelmintic.txt` | 驱虫药（阿苯达唑 2 岁以下不宜、2 岁以上顿服、蛲虫 2 周后重复；甲苯达唑；全家同治与环境消毒） |
| 12 | `ped-drug2-12-skin-infection.txt` | 皮肤感染外用药（脓疱疮莫匹罗星/夫西地酸；头癣口服灰黄霉素/特比萘芬；疥疮 5% 扑灭司林 2 月龄+、10% 硫磺软膏） |
| 13 | `ped-drug2-13-oral-care.txt` | 鹅口疮与防龋（制霉菌素混悬液、2% 碳酸氢钠；含氟牙膏 1000ppm+、3 岁以下米粒量、涂氟与窝沟封闭） |
| 14 | `ped-drug2-14-myopia-atropine.txt` | 近视防控用药（0.01% 硫酸阿托品滴眼液 2024 年 3 月获批、每晚 1 滴、3～6 个月复查；畏光与反弹；散瞳验光） |

数值与年龄限制均对照公开说明书与指南核对：玛巴洛沙韦说明书（罗氏，5 岁及以上、体重给药）、国家药监局阿苯达唑说明书（2 岁以下不宜）、国家卫健委《性早熟诊疗指南（试行）》《近视防治指南（2024 年版）》、KDIGO 2025 儿童肾病综合征指南（泼尼松 2mg/kg/d 最大 60mg、环磷酰胺累积剂量）、中国儿童遗尿症管理专家共识（2025 年，去氨加压素 0.2→0.6mg、加量至 ≥0.4mg 7 天内监测血钠）。

### 13.3 接入与执行

- 语料文件：`D:/medical-qa/data/collector/corpus/pediatric-drugs-2-2026-12-26.json`（仓库副本 `data/collector/corpus/`）。
- `import-pediatric-inbox.js` 已支持 `--corpus <path>`，归档目录按语料文件名自动生成；本次 `node scripts/import-pediatric-inbox.js --corpus data/collector/corpus/pediatric-drugs-2-2026-12-26.json` 写入 14 个 `.txt`。
- 新增 `scripts/run-collector-inbox.js`：管理员登录经网关 `POST /api/v1/knowledge/collector/run {source:"inbox", autoPublish:true}` 并打印汇总（可 `--no-publish`）。

### 13.4 结果

- 接口返回：`result=OK fetched=14 inserted=14 skipped=0 failed=0 chunks=56 published=14 vectorized=56 vectorizeDeferred=false durationMs=16133`（HTTP 16.2s，`sources:[inbox: fetched 14, inserted 14, chunks 56, 361ms]`）。
- 入库质量：14 篇全部 `PUBLISHED + APPROVED + PARSED`、`chunk_count=4`（56 切片）、向量 56/56、审核 14 条、标签绑定 14 篇。
- 总量核对：`medical_document` 125 → **139**、`medical_chunk` 588 → **644**、ES `medical_chunk_read` **644**（向量缺失 0）。
- 召回抽查：`node scripts/verify-pediatric-recall.js` 扩至 **21 题**（第一批 8 题 + 第二批 13 题），**21/21 PASS**；第二批 13 题全部 Top1 命中，第一批 6 题 Top1、奥司他韦与退热药 2 题 Top2（Top1 为同主题新增文档或原有科普）。
- 收尾：`--corpus ... --archive` 已把 14 个投稿箱文件归档到 `data/collector/archive/pediatric-drugs-2-2026-12-26`（inbox 仅剩 `README`）。

### 13.5 回退

按 `created_by='collector'` 且标题/`source_url` 匹配 `ped-drug2-` 前缀定位，走正常下线/删除接口（同步清理 ES 并保留审计）；或按第 12.4 节整批撤下儿童专题。

## 14. 儿童用药第三批（2026-12-26，16 篇）

### 14.1 缺口盘点

第二批入库后全库 139 篇 / 644 切片，按关键词统计切片命中数发现以下方向仍为空白（命中 0）：`英夫利西单抗`、`生物制剂`、`昂丹司琼`、`地高辛`、`卡托普利`、`呋塞米`、`利培酮`、`氟西汀`、`青蒿素`、`奥马珠单抗`、`纳洛酮`、`朱砂`、`马兜铃酸`、`葡萄糖酸钙`、`氧化锌`；`异烟肼/利福平` 仅 1 条、`左甲状腺素/胰岛素/肾上腺素` 亦为成人向内容。据此补第三批 16 篇，全部为 `DRUG` 分类。

### 14.2 清单（`pediatric-drugs-3-2026-12-26.json`，文件名前缀 `ped-drug3-`）

| # | 文件 | 主题与要点 |
|---|---|---|
| 01 | `ped-drug3-01-tb.txt` | 儿童抗结核（2HRZE/4HR；异烟肼 10mg/kg 最大 300mg、利福平 15mg/kg 最大 600mg、吡嗪酰胺 35mg/kg、乙胺丁醇 20mg/kg；潜伏感染 6～9H/3HR/4R/3HP；肝毒性与维生素 B6） |
| 02 | `ped-drug3-02-hp.txt` | 儿童幽门螺杆菌（2022 共识指征；克拉霉素耐药>15% 时 ≥6 岁首选含铋四联 14 天；奥美拉唑 1～2、阿莫西林 50、克拉霉素 15～20、甲硝唑 20～30 mg/kg/d；停药 4 周后复查） |
| 03 | `ped-drug3-03-ibd-biologics.txt` | 炎症性肠病与生物制剂（英夫利西单抗 6～17 岁 CD 5mg/kg 0/2/6 周后每 8 周；阿达木单抗 ≥6 岁按体重分档；维得利珠/乌司奴多为超说明书；结核乙肝筛查、HSTCL 风险、活疫苗禁忌） |
| 04 | `ped-drug3-04-antiemetic.txt` | 止吐与晕动（昂丹司琼 0.15mg/kg 最大 8mg、术后 0.1mg/kg；茶苯海明 1～6 岁 12.5～25mg、7～12 岁 25～50mg；东莨菪碱贴片 7 岁以下禁用、8～15 岁 1 枚；呕吐补液与急诊信号） |
| 05 | `ped-drug3-05-heart-failure.txt` | 心衰与先心病（地高辛口服维持按年龄 2.5～6μg/kg/次 q12h、血药 0.5～0.9ng/mL；呋塞米 0.5～1mg/kg 静注、1～3mg/kg 口服；卡托普利 0.1～0.3mg/kg tid；螺内酯与卡维地洛） |
| 06 | `ped-drug3-06-hypertension.txt` | 儿童高血压（先查继发病因；卡托普利 0.1～0.3mg/kg tid、依那普利 0.08～0.6mg/kg/d、氨氯地平 0.05～0.3mg/kg/d 最大 0.6、氢氯噻嗪 1～3mg/kg/d；氨氯地平是唯一获批儿童用法的 CCB） |
| 07 | `ped-drug3-07-congenital-hypothyroidism.txt` | 先天性甲减（生后 48h～7 天足跟血 TSH；重度 FT4<5pmol/L 用 L-T4 10～15μg/kg/d、轻度 10、FT4 正常 5～10；1～2 周首查、1 岁内每 1～3 月复查；过量与停药误区） |
| 08 | `ped-drug3-08-type1-diabetes.txt` | 1 型糖尿病与胰岛素（起始 0.5～1.0IU/kg/d 基础-餐时；DKA 先补液 10～20mL/kg、1 小时后 0.05～0.1IU/kg/h 输注、不静推；15-15 低血糖处理；不口服降糖药替代） |
| 09 | `ped-drug3-09-child-psychiatry.txt` | 儿童精神科用药（氟西汀 ≥8 岁抑郁/≥7 岁 OCD、舍曲林 ≥6 岁 OCD、艾司西酞普兰 ≥12 岁；25 岁以下自杀黑框警告与前 4 周监测；利培酮/阿立哌唑、锂盐 0.8～1.2mmol/L、不可骤停） |
| 10 | `ped-drug3-10-malaria.txt` | 儿童疟疾（输入性；重型首选青蒿琥酯 2.4mg/kg 0/12/24h 后每日 1 次；备选蒿甲醚 3.2mg/kg、奎宁 20mg/kg 负荷；轻症 ACT 按体重分档；伯氨喹前查 G6PD） |
| 11 | `ped-drug3-11-asthma-biologics.txt` | 重症哮喘生物制剂（奥马珠单抗 ≥6 岁、IgE 30～1300IU/mL、按表 q2～4w、前 3 次观察 2h；美泊利单抗 ≥6 岁 40/100mg q4w；本瑞利单抗 ≥12 岁；度普利尤单抗 ≥12 岁） |
| 12 | `ped-drug3-12-emergency-drugs.txt` | 急救用药与家庭药箱（肾上腺素 0.01mg/kg 1:1000 大腿外侧最大 0.5mg、自动笔 0.15/0.3mg；CPR 30:2/15:2、2J/kg→4J/kg、胺碘酮 5mg/kg；惊厥咪达唑仑 0.2mg/kg、地西泮 0.3mg/kg 静推/0.5mg/kg 直肠；10% 葡萄糖 2～5mL/kg） |
| 13 | `ped-drug3-13-tcm-safety.txt` | 中成药安全（朱砂硫化汞、雄黄二硫化二砷、小儿惊风类含重金属不自行用、6 月以下禁用；马兜铃酸致肾间质纤维化、雷公藤、何首乌；中药注射剂致敏；认准国药准字） |
| 14 | `ped-drug3-14-vitamin-a-calcium.txt` | 维生素 A 与钙锌（WHO 6～59 月龄每 4～6 月 10 万～20 万 IU、中毒表现；维生素 D 400IU/600IU；奶量足无需补钙；腹泻补锌 10/20mg 10～14 天；头发微量元素检测不可靠） |
| 15 | `ped-drug3-15-ent-topicals.txt` | 鼻耳外用药（羟甲唑啉 <2 岁禁用、2～6 岁遵医、≤7 天；赛洛唑啉 0.05% ≥6 岁；萘甲唑啉不推荐；0.3% 氧氟沙星滴耳液耳浴 10 分钟、禁用氨基糖苷类滴耳；耵聍软化） |
| 16 | `ped-drug3-16-dosing-safety.txt` | 剂量计算与给药安全（1～6 岁 年龄×2+8、7～10 岁 年龄×3+2；≤30kg 体表面积 体重×0.035+0.1、>30kg (体重-30)×0.02+1.05、Mosteller；浓度换算、专用量具、缓控释不掰、吐出补服判断） |

剂量与年龄门槛均对照公开资料核对：WHO《儿童结核病管理指南》与《肺结核基层诊疗指南》、《中国儿童幽门螺杆菌感染诊治专家共识（2022）》、英夫利西单抗说明书、欧洲内分泌参考网先天性甲减共识解读、WHO 儿童与青少年 1 型糖尿病指南、中国抑郁障碍防治指南（2025）与 FDA 抗抑郁药黑框警告、WHO 疟疾治疗指南、儿童哮喘生物制剂综述（Pediatr Pulmonol / JACI）、墨尔本皇家儿童医院过敏性休克临床指南、MSD 诊疗手册（儿童心衰地高辛剂量表）等。

### 14.3 接入与执行

- 语料文件：`D:/medical-qa/data/collector/corpus/pediatric-drugs-3-2026-12-26.json`（仓库副本 `data/collector/corpus/`）。
- `node scripts/import-pediatric-inbox.js --corpus data/collector/corpus/pediatric-drugs-3-2026-12-26.json` 写入 16 个 `.txt` 到投稿箱。
- `node scripts/run-collector-inbox.js` 触发入库（`source=inbox`，`autoPublish:true`）。

### 14.4 结果

- 接口返回：`result=OK fetched=16 inserted=16 skipped=0 failed=0 chunks=64 published=16 vectorized=64 vectorizeDeferred=false durationMs=17976`（HTTP 18.0s，`inbox: fetched 16, inserted 16, chunks 64, 459ms`）。
- 入库质量：16 篇全部 `PUBLISHED + APPROVED + PARSED`、`chunk_count=4`（64 切片）、向量 64/64、审核 16 条、标签绑定 16 篇、无向量缺失。
- 总量核对：`medical_document` 139 → **155**、`medical_chunk` 644 → **708**、ES `medical_chunk_read` **708**（PG = ES）。
- 召回抽查：`verify-pediatric-recall.js` 扩至 **37 题**（第一批 8 + 第二批 13 + 第三批 16），**37/37 PASS**；命中名次 **32 题 Top1、4 题 Top2、1 题 Top4**（高血压题 Top4，为成人降压药科普排在前面；1 型糖尿病题 Top2）。
- 收尾：`--corpus ... --archive` 已把 16 个投稿箱文件归档到 `data/collector/archive/pediatric-drugs-3-2026-12-26`（inbox 仅剩 `README`）。
- 至此儿童专题累计 **54 篇 / 216 切片**：儿童疾病 13 篇 + 儿童用药 41 篇（11 + 14 + 16）。

### 14.5 回退

按 `created_by='collector'` 且 `source_url` 匹配 `collector://inbox/ped-drug3-%` 前缀（或标题前缀）定位，走正常下线/删除接口（同步清理 ES 并保留审计）；或按第 12.4 节整批撤下儿童专题。

---

## 15. 儿童专题第四批：抗真菌、抗凝抗血小板、被动免疫、对比剂与辐射安全（2026-12-26）

### 15.1 查缺依据

第四批前全库 155 篇 / 708 切片。按关键词查 `medical_chunk` 命中数为 0 或明显不足的方向：两性霉素 B、伏立康唑、卡泊芬净、米卡芬净均为 0，肝素 0、维生素 K 0、纤溶 0，乙肝免疫球蛋白 0、被动免疫 0，钆 0、对比剂 0、造影剂仅 2、辐射 1；华法林 3、氯吡格雷 1、丙种球蛋白 2 均为成人向或零散提及。据此确定 4 个方向 18 篇（17 篇 DRUG + 1 篇 EXAMINATION）。

### 15.2 入库清单（`pediatric-drugs-4-2026-12-26.json`，18 篇 / 72 切片）

| # | 文件名 | 主题与要点 |
|---|---|---|
| 01 | `ped-drug4-01-antifungal-candidemia.txt` | 侵袭性念珠菌病与念珠菌血症（氟康唑 8～12mg/kg/d 最大 800mg；卡泊芬净 70→50mg/m² 最大 70mg/d；米卡芬净 2～4mg/kg/d；两性霉素 B 脂质体 3mg/kg；棘白菌素首选重症、拔除中心导管、血培养转阴后 ≥14 天、查眼底） |
| 02 | `ped-drug4-02-antifungal-aspergillosis.txt` | 侵袭性曲霉病与伏立康唑（2 岁及以上 9mg/kg q12h 最大 350mg；≥15 岁 6→4mg/kg q12h；TDM 谷浓度 1～5.5mg/L；两性霉素 B 脂质体 3～5mg/kg；CYP2C19 相互作用、光敏与骨膜炎） |
| 03 | `ped-drug4-03-antifungal-cryptococcus-neonate.txt` | 隐球菌病与新生儿念珠菌（诱导两性霉素 B 脱氧胆酸盐 1mg/kg + 氟胞嘧啶 100mg/kg/d，巩固氟康唑 10～12mg/kg/d；颅内压管理；VLBW 氟康唑预防 3mg/kg 每周 2 次；脂质体 3～5mg/kg） |
| 04 | `ped-drug4-04-antifungal-skin.txt` | 浅表真菌病（体股癣/足癣外用特比萘芬、酮康唑；花斑癣酮康唑洗剂；甲真菌病特比萘芬 5～10mg/kg/d 按体重分档；孢子丝菌病伊曲康唑 5mg/kg/d；伊曲康唑胶囊需胃酸、口服液空腹） |
| 05 | `ped-drug4-05-antifungal-safety.txt` | 抗真菌药安全与相互作用（唑类 TDM、CYP 相互作用与禁忌、肝毒性与 QT；两性霉素 B 肾毒性与电解质、输注反应；棘白菌素安全性；不无指征长期口服唑类） |
| 06 | `ped-drug4-06-vte-heparin.txt` | 儿童 VTE 与肝素（UFH 负荷 75～100U/kg 后 20/28U/kg/h、aPTT 1.5～2.5 倍或抗 Xa 0.35～0.7；依诺肝素 <2 月 1.5mg/kg、≥2 月 1mg/kg q12h、抗 Xa 目标 0.5～1.0 及四档调量；疗程 ≥3 个月） |
| 07 | `ped-drug4-07-warfarin-inr.txt` | 华法林与 INR（起始 0.2mg/kg 最大 10mg 第 1 天，随后 0.1mg/kg 最大 5mg×3 天、按 INR 调整；目标 2～3、机械二尖瓣/巨大冠脉瘤 2.5～3.5；监测频率、维生素 K 饮食恒定、出血与 INR 过高处理） |
| 08 | `ped-drug4-08-doac-children.txt` | 直接口服抗凝药（利伐沙班 ≥30kg 15/20mg qd、12～30kg 5mg bid（EINSTEIN-Jr）、FDA 起最小胎龄 37 周且体重 2.6kg；达比加群 ≥3 月龄/3kg 起；eGFR<30、ALT>5×ULN、强 P-gp 诱导剂禁忌；依从性与术前停药） |
| 09 | `ped-drug4-09-antiplatelet-children.txt` | 抗血小板（川崎病急性期阿司匹林 30～50mg/kg/d 分 3 次、退热后 3～5mg/kg qd；冠脉病变长期；巨大冠脉瘤联用华法林/低分子肝素；氯吡格雷 0.2～1mg/kg/d；双嘧达莫 2～5mg/kg/d；水痘/流感停阿司匹林） |
| 10 | `ped-drug4-10-thrombolysis-reversal.txt` | 溶栓与抗凝逆转（阿替普酶 0.1～0.5mg/kg/h 3～6h 或导管相关低剂量 0.05～0.1mg/kg/h、纤维蛋白原 >100mg/dL、血小板 >5 万；鱼精蛋白 1mg/100U 肝素；华法林用 PCC + 维生素 K1；DOAC 拮抗剂；HIT 识别与换用非肝素抗凝） |
| 11 | `ped-drug4-11-ivig.txt` | IVIG 应用与安全（川崎病 2g/kg 单次 12～24h、5～10 天内；ITP 0.8～1g/kg；GBS 0.4g/kg/d×5；免疫缺陷替代 0.4～0.6g/kg q3～4 周/SCIG；输注速率 0.01→0.08mL/kg/min；无菌性脑膜炎、溶血、血栓、肾损伤、IgA 缺乏禁用、活疫苗推迟） |
| 12 | `ped-drug4-12-rabies-pep.txt` | 狂犬病暴露后预防（2023 版规范：Ⅰ/Ⅱ/Ⅲ 级判定；伤口冲洗 15 分钟；狂犬病免疫球蛋白 20IU/kg 伤口浸润、马源血清 40IU/kg 皮试；5 针 0/3/7/14/28 或 2-1-1；2 岁上下注射部位；7 天内补注被动免疫；再次暴露处置） |
| 13 | `ped-drug4-13-tetanus-hepb.txt` | 破伤风与乙肝被动免疫（TIG 250IU 肌注/伤口浸润、污染严重加倍、免皮试；TAT 1500～3000IU 需皮试；乙肝母婴阻断 HBIG 100IU + 首剂疫苗 12 小时内、<2000g 加 1/2/7 月、7～12 月查 HBsAg/抗-HBs；职业/性暴露 HBIG 200～400IU；母乳喂养） |
| 14 | `ped-drug4-14-rsv-mab-other-ig.txt` | RSV 单抗与其他被动免疫（尼塞韦单抗 <5kg 50mg、≥5kg 100mg 单次肌注、保护约 5 个月、可与常规疫苗同时；帕利珠单抗 15mg/kg 每月×≤5 剂；水痘带状疱疹免疫球蛋白、麻疹免疫球蛋白、甲肝免疫球蛋白；不用于“增强免疫力”） |
| 15 | `ped-drug4-15-iodinated-contrast.txt` | 含碘对比剂（非离子型次高渗/等渗；1～2mL/kg 通常 1.5mL/kg、流速≤3mL/s、加温 37℃；不常规皮试；轻中重度过敏样反应处理、肾上腺素 0.01mg/kg 最大 0.3～0.5mg；3 岁以下 3 周内查甲状腺功能；二甲双胍停 48h、水化） |
| 16 | `ped-drug4-16-gadolinium-contrast.txt` | 钆对比剂（线性 vs 大环类、EMA 停用线性静脉；优选大环类；0.1mmol/kg、钆塞酸二钠 0.025mmol/kg；新生儿小婴儿手推最低剂量；NSF 危险因素与对策；急性反应处理；重复间隔 4 小时/7 天） |
| 17 | `ped-drug4-17-contrast-extravasation-oral.txt` | 外渗与口服对比剂（停注保留针回抽、抬高冷敷、记录量、观察 2～4h、大量/筋膜室综合征外科会诊与透明质酸酶；预防：前臂粗静脉 22～24G、流速≤3mL/s、生理盐水试推；硫酸钡禁忌（穿孔、食管气管瘘、食管闭锁、结肠梗阻、咽麻痹）、误吸与钡肺、等渗碘水替代；检查后多饮水观察排便） |
| 18 | `ped-drug4-18-radiation-protection.txt` | 儿童 CT 辐射防护（分类 EXAMINATION；儿童敏感性 2～3 倍；国家卫健委《X 射线计算机体层成像儿童诊断参考水平标准（2025-02-08 发布、2025-07-01 实施）》头/胸/腹三部位 4 个年龄段 DLP 的 P25/P50/P75 值；正当性与最优化：超声/MRI 优先、低剂量参数、屏蔽、避免多期与重复、症状记录与旧片复查） |

剂量与年龄门槛核对来源：IDSA 念珠菌病/曲霉病指南与儿童真菌病治疗表（PMC7996787、PMC9428207）、《儿童静脉血栓栓塞抗凝文献》（PMC10722443、PMC6302520）、FDA/EMA 与 EINSTEIN-Jr、JCS/JSCS 2020 川崎病指南解读（PMC7969191）、IVIG 川崎病共识（PMC8480171）与药监局免疫球蛋白说明书、《狂犬病暴露预防处置工作规范（2023 年版）》、国家免疫规划乙肝程序与 TIG 说明书、《新生儿常见呼吸道病毒感染预防的专家建议（2024）》、《钆对比剂安全合理使用全程化药学服务共识》、碘对比剂使用指南与硫酸钡说明书、`X 射线计算机体层成像儿童诊断参考水平标准（2025）`。

### 15.3 接入与执行

- 语料文件：`D:/medical-qa/data/collector/corpus/pediatric-drugs-4-2026-12-26.json`（仓库副本 `data/collector/corpus/`）。
- `node scripts/import-pediatric-inbox.js --corpus data/collector/corpus/pediatric-drugs-4-2026-12-26.json` 写入 18 个 `.txt`。
- `node scripts/run-collector-inbox.js` 触发入库（`source=inbox`，`autoPublish:true`）。

### 15.4 结果

- 首次入库 `fetched=18 inserted=17 skipped=1 failed=0 chunks=69`；排查为两处数据问题：
  1. `ped-drug4-11-ivig.txt` 的 `sourceUrl` 复用 `PMC8480171`（与第一批川崎病文档相同），被 `source_url` 幂等去重跳过 → 改为药监局免疫球蛋白说明书链接；
  2. `ped-drug4-14-rsv-mab-other-ig.txt` 第四章用 `1. 2. 3. 4.` 开头，被章节切片器识别为标题，多切 1 片且第 1 片与第 2 片错位（`chunk_count=5`）→ 改为 `（1）～（4）`；将该文档走 `offline → DELETE` 下线删除（事件同步清 ES），重渲染后重新采集。
- 修正后补采：`result=OK fetched=18 inserted=2 skipped=16 failed=0 chunks=8 published=2 vectorized=8`（1.7s），RSV 篇恢复为 4 切片。
- 入库质量：18 篇全部 `PUBLISHED + APPROVED + PARSED`、`chunk_count=4`（72 切片）、向量 72/72、审核 18 条、标签绑定 18 篇；分类 17 篇 `DRUG` + 1 篇 `EXAMINATION`。
- 总量核对：`medical_document` 155 → **173**、`medical_chunk` 708 → **780**、ES `medical_chunk_read` **780**（PG = ES）。
- 召回抽查：`verify-pediatric-recall.js` 扩至 **53 题**，**53/53 PASS**；命中名次 **47 题 Top1、5 题 Top2、1 题 Top4**（儿童高血压题）；第四批 16 题中 15 题 Top1、IVIG 题第 2 名（第 1 名为同主题的川崎病抗血小板篇）。
- 收尾：18 个投稿箱文件归档到 `data/collector/archive/pediatric-drugs-4-2026-12-26`（inbox 仅剩 `README`）。
- 至此儿童专题累计 **72 篇 / 288 切片**：儿童疾病 13 篇 + 儿童用药/被动免疫 58 篇 + 影像检查辐射防护 1 篇（11 + 14 + 16 + 17 + 1）。

### 15.5 回退

按 `created_by='collector'` 且 `source_url` 匹配 `collector://inbox/ped-drug4-%`（或标题/入库时间定位），走正常下线/删除接口（同步清理 ES 并保留审计）；或按第 12.4 节整批撤下儿童专题。注意：文档 11～17 的外部链接为指南/文献 URL，无法按 URL 前缀筛选时按 `id >= 2136702842625458177` 或标题核对。

---

## 16. 第五批：FDA 说明书儿童用药要点（102 篇）

### 16.1 数据来源与筛选

- 数据源：美国 FDA openFDA `drug/label` 接口（DailyMed SPL 说明书，公有领域）。按 `openfda.generic_name:"<通用名>" AND _exists_:pediatric_use` 取 `effective_time` 最新一条，逐药存档后整理。
- 全量面：openFDA 药品标签 266,365 条（含历史版本），`pediatric_use` 非空 70,072 条；再限定 `pediatric_use` 含 children 且 `dosage_and_administration` 含 mg/kg 为 5,544 条、去重通用名 194 个。
- 实际收录：从上述名单中选 **102 个儿科常用药**，按治疗领域分布：抗感染（抗菌 26、抗病毒 4、抗真菌 5）35 篇、呼吸与抗过敏 8 篇、糖皮质激素 3 篇、神经与精神 26 篇、心血管 13 篇、消化 8 篇、内分泌与免疫 5 篇、急救与麻醉 4 篇。含头孢类 10 个、青霉素类 3 个、大环内酯 2 个、林可酰胺 1 个、碳青霉烯 1 个、氨基糖苷 2 个、磺胺 1 个；以及退热/哮喘/抗过敏、抗癫痫 11 个、精神科 14 个、降压/利尿/抗心律失常 13 个、PPI/H2/止吐 8 个、胰岛素相关基础药与甲状腺素等。
- 许可：FDA 标签为美国政府作品（公有领域）；本批为中文要点整理，非逐字翻译。

### 16.2 文档结构与格式

- 每篇 4 段固定结构（对应 4 个切片）：**一、药品概述与儿童适应证；二、儿童用法用量；三、儿童用药警示与禁忌；四、家长用药提示**；平均约 374 字/篇，合计约 3.8 万字。
- 元数据：`fileName=fda-drug-001`～`102-<slug>.txt`；`title=<中文药名>（FDA说明书儿童用药要点）`；`categoryCode=DRUG`；`tags=儿童用药,FDA说明书,<中文药名>`；`sourceUrl=https://dailymed.nlm.nih.gov/dailymed/search.cfm?labeltype=all&query=<英文通用名>`；`publishDate=2026-12-26`。
- 合规与定位：每篇入库时由采集链路统一追加免责声明；内容基于美国说明书与儿科常用标准，**与中国说明书可能存在差异，仅作资料参考与检索验证，不作为临床实战经验、处方依据或直接用药指导**，具体用药须遵中国说明书与医生/药师意见。本批及前四批儿童专题语料均按此口径使用，不纳入临床审签/实战流程。

### 16.3 入库结果

- 投稿箱写入 102 个 `.txt`（`node scripts/import-pediatric-inbox.js --corpus data/collector/corpus/pediatric-fda-drugs-2026-12-26.json`）。
- 采集受 `max-items-per-run=50` 限制，分三次完成：`inserted=50`（chunks 200）→ `inserted=50, skipped=50`（chunks 200）→ `inserted=2, skipped=100`（chunks 8）；合计 102 篇 / 408 切片，全部 `PUBLISHED + APPROVED + PARSED`，审核 102 条、标签绑定 102 篇。
- 向量：采集后异步回填每批 100 条，剩余 108 条经 `POST /api/v1/knowledge/vectorization/backfill` 两轮补齐（`pending 108→0`，`indexed 1188/1188`）。
- 总量：文档 **173 → 275**、切片 **780 → 1188**；ES 读别名 `medical_chunk_read = 1188` 与 PG 一致。
- 归档：102 个投稿箱文件移至 `data/collector/archive/pediatric-fda-drugs-2026-12-26`，inbox 仅剩 `README`。

### 16.4 召回抽查

- `scripts/verify-pediatric-recall.js` 扩至 **68 题**（前四批 53 题 + 第五批 15 题：阿莫西林克拉维酸钾、头孢曲松、头孢克肟、孟鲁司特、普萘洛尔、依那普利、地西泮、左甲状腺素、去氨加压素、甲氨蝶呤、利培酮、哌甲酯、奥司他韦、头孢氨苄、丙戊酸），经网关 `GET /api/v1/knowledge/rag/search` 实测 **68/68 PASS**（59 题 Top1、6 题 Top2、1 题 Top3、2 题 Top4）。
- 新增语料带来一处断言调整：原题“孩子腿上长癣、指甲得灰指甲能吃特比萘芬吗？”此前断言关键词为旧文中的“浅表真菌”，新文档《特比萘芬（FDA说明书儿童用药要点）》进入 Top5 后将旧文挤出；医学上该题答“特比萘芬”更准确，已把断言改为 `特比萘芬`。

### 16.5 回退与后续

- 语料文件：`data/collector/corpus/pediatric-fda-drugs-2026-12-26.json`（102 条，已同步到仓库 `data/collector/corpus/`）。
- 回退：按 `created_by='collector'` 且 `title like '%（FDA说明书儿童用药要点）%'`（或 `source_url like '%dailymed.nlm.nih.gov%'`）定位，走正常下线/删除接口（同步清理 ES 并保留审计）；或按第 12.4 节整批撤下儿童专题。
- 后续可做：从 openFDA 严格筛选名单（194 个通用名）继续补剩余药；或接 EMLc 2025 目录、NMPA 儿童品种清单，形成“目录-词表-说明书摘要”三层。

---

## 17. 第六批：路线①②全量词表与目录整理（25 篇）

### 17.1 数据来源与口径

- **路线① chinese-medical-kg（MIT）**：`nmpa_domestic.xlsx` 国产药品本位码 164,474 行 / 18,938 品名，按品名含「儿童/小儿/婴儿/新生儿/幼儿」筛出 2,536 行 / 351 品种（颗粒散剂 132、片剂丸剂 116、口服液糖浆 72、注射剂 14、外用栓剂吸入 12、其他 6；国药准字 Z 267、H/B 84）；`nmpa_import.xlsx` 进口药品 3,141 行；`icd10.xlsx` 疾病诊断编码 35,862 条，儿科相关词筛出 2,970 条。
- **路线② WHO EMLc 2025（第 10 版，CC BY-NC-SA 3.0 IGO）**：`emlc2025.pdf` / `emlc2025.txt`，DOI `10.2471/B09475`。按字母索引与正文交叉解析出 30 章 / 127 节 / 374 条索引条目（370 条与正文精确对应），含 12 处 `a` 年龄或体重限制标记；第 24 章「精神与行为障碍」本版仅列节标题未列药品。
- 原始探测文件在 `D:/medical-qa/data/tmp/probe/`；结构化中间产物 `routes_raw.json`、`emlc_parsed.json`；语料 `data/collector/corpus/kg-emlc-catalog-2026-12-26.json`（25 篇，约 4.1 万字，已同步仓库）。

### 17.2 篇目分布

| 分组 | 篇数 | 内容 |
|---|---|---|
| NMPA 本位码目录（`kg-nmpa-01`～`08`） | 8 | 儿童相关品种总览、颗粒与散剂、口服溶液与糖浆、片剂与丸剂、注射剂与外用/栓剂/吸入、中成药（国药准字Z）、化学药与生物制品（国药准字H/B）、进口药品字段与检索口径 |
| ICD-10 编码参考（`kg-icd10-01`～`06`） | 6 | 感染与寄生虫、呼吸系统、消化系统、神经与精神行为、内分泌/血液免疫/围产期/先天异常、损伤中毒/皮肤五官/症状体征 |
| WHO EMLc 2025 目录（`emlc-01`～`11`） | 11 | 麻醉镇痛与抗过敏急救、解毒剂与神经系统、抗蠕虫与抗菌（AWaRe）、抗结核/抗真菌/抗病毒/抗原虫、囊性纤维化与抗肿瘤、血液与心血管、皮肤/消毒/利尿/消化、内分泌与疫苗、肌松/眼科/围产/精神/呼吸、电解质/维生素/耳鼻喉/关节/牙科、全目录索引与版本许可 |

- 每篇 4 章「一、二、三、四」，条目均取自原始词表与目录（中文译名仅覆盖常见药，其余保留 WHO 英文原名）；正文无 `1. 2. 3.` 编号行；`source_url` 使用 `#nmpa-*`、`#icd10-*`、`#emlc-*` 唯一锚点区分篇目。
- **定位**：全部标注「参考」，仅作词表对照与检索验证，不作为临床实战经验、处方依据或直接用药指导；EMLc 篇附 WHO 译文免责声明与非官方译文说明。

### 17.3 入库结果与验收

- 投稿箱写入 25 个 `.txt` → 单次采集 `result=OK fetched=25 inserted=25 skipped=0 failed=0 chunks=126 published=25 vectorized=100 deferred=false`（23.9s）；长章节由 `DocumentParseService` 按长度自动拆片，25 篇切片分布为 4 片 8 篇、5 片 8 篇、6 片 9 篇，合计 126 片，均 `PUBLISHED + APPROVED + PARSED`。
- 向量：采集后异步回填 100 条，余 26 条经 `POST /api/v1/knowledge/vectorization/backfill` 一轮补齐（`indexed 1314/1314`、`pending=0`）；ES 读别名 `medical_chunk_read = 1314` 与 PG 一致。
- 总量：文档 **275 → 300**、切片 **1188 → 1314**（儿童专题 174 → 199 篇 / 696 → 822 切片）。
- 召回抽查：新增 `scripts/verify-catalog-recall.js` 12 题 **12/12 PASS**；原有 `verify-pediatric-recall.js` 68 题 **68/68 PASS**，无回归。
- 归档：25 个投稿箱文件移至 `data/collector/archive/kg-emlc-catalog-2026-12-26`，inbox 仅剩 `README`。

### 17.4 回退

按 `created_by='collector'` 且标题含「（参考）」或「ICD-10编码参考」定位（或 `source_url` 含 `#nmpa-`、`#icd10-`、`#emlc-`），走正常下线/删除接口（同步清理 ES 并保留审计）；或按第 12.4 节整批撤下儿童专题。

---

## 18. 第七批：openFDA 严格名单剩余通用名（92 篇）

### 18.1 名单来源与补齐过程

- 按 `pediatric_use:children AND dosage_and_administration:"mg/kg" AND _exists_:pediatric_use` 聚合 `openfda.generic_name.exact`，复现严格名单 **194 个通用名**；上书 `ofda_gen1000.json`。上一批已收 102 个（`fda-drug-001`～`102`），本轮补齐剩余通用名，经盐型/剂型规范化去重后成 **92 篇**（`fda-drug-103`～`194`）。
- 92 个名称含 81 个严格名单内未覆盖单药及 11 个 strictExists 常见儿科药（阿托品、氢化可的松、多巴胺、多巴酚丁胺、右美托咪定、罗库溴铵、琥珀胆碱、氟马西尼、对乙酰氨基酚、羟嗪、枸橼酸咖啡因）。
- 抓取：`search=openfda.generic_name:"<通用名>" AND _exists_:pediatric_use` 取 `effective_time` 最新，标签存档 `data/tmp/fda/labels_rest/`（92 个 JSON）与 `rest92_meta.json`。
- 质量修正：首抓 5 个失败（`darunavir`、`tocilizumab`、`etanercept`、`olanzapine-fluoxetine`、`hydroxyzine`）经换查询条件重试补齐；15 个首次抓到成人/非儿科剂型（如利多卡因贴剂、乙酰唑胺缓释胶囊、贝那普利复方、肾上腺素牙科复方、西罗莫司成人剂型、环孢素滴眼液、布洛芬大片、酮康唑洗剂、生长激素 AIDS 消耗、亚甲蓝泌尿复方、阿托品止泻复方、氢化可的松眼膏、氯化钙 RCA 专用、咖啡因麦角胺复方、对乙酰氨基酚复方）改用儿科相关查询条件重抓。

### 18.2 格式与合规

- 每篇四章「一、药品概述与儿童适应证｜二、儿童用法用量｜三、儿童用药警示与禁忌｜四、家长用药提示」，共 92 篇 / 41,542 字 / 均 452 字；`categoryCode=DRUG`；`tags=儿童用药,FDA说明书,<中文药名>`；`sourceUrl=https://dailymed.nlm.nih.gov/dailymed/search.cfm?labeltype=all&query=<英文通用名>`（与上批 102 篇无重复）；`publishDate=2026-12-26`。
- 定位与前批一致：仅作资料参考与检索验证，不作为临床实战经验、处方依据或直接用药指导；采集链路统一追加免责声明。对特殊级药物（基因治疗、单抗、解毒剂、化疗药）在摘要中明示专科使用与监测要求。

### 18.3 入库结果与验收

- 投稿箱 92 个 `.txt` → 受 `max-items-per-run=50` 限制分两轮采集：`inserted=50 chunks=200` + `inserted=42 skipped=50 chunks=168`（合计 92 篇 / 368 切片），全部 `PUBLISHED + APPROVED + PARSED`。
- 向量：异步回填 100 条后余 68 经 2 轮 backfill 补齐（`indexed 1682/1682`、`pending=0`）；ES 读别名 `medical_chunk_read = 1682` 与 PG 一致。
- 总量：文档 **300 → 392**、切片 **1314 → 1682**（儿童专题 199 → 291 篇 / 822 → 1190 切片）；FDA 说明书两批合计 **194 篇 / 776 切片**、逐篇 `chunk_count=4`；审核记录 392 条。
- 召回抽查：`verify-pediatric-recall.js` 由 68 题扩至 **94 题**（本批新增 26 题），**94/94 PASS**（Top1 83、Top2 8、Top3 3）；`verify-catalog-recall.js` **12/12 PASS**。
- 归档：92 个投稿文件移至 `data/collector/archive/pediatric-fda-drugs-2-2026-12-26`，inbox 仅剩 `README`。

### 18.4 回退

按 `created_by='collector'` 且标题含「（FDA说明书儿童用药要点）」并通过 `id` 范围（本批 `id >= 2136840101666148353`）或 `source_url` 属于本批 92 个英文通用名定位，走正常下线/删除接口（同步清理 ES 并保留审计）；语料文件 `data/collector/corpus/pediatric-fda-drugs-2-2026-12-26.json`。

## 19. 标签 P2：白名单与规范治理（2026-12-27）

承接 P0（分页 + 远程搜索）与 P1（定时清理无引用 `COLLECT_` 自动标签），P2 从「入口约束」控制标签基数，避免同义/异形标签反复生成。

### 19.1 变更内容

- `TagNameNormalizer`（`medical-ai-common`）：NFKC 全半角归一 → 零宽/控制字符转空白 → 空白压缩 → 去除首尾分隔符 → 按上限截断；`key()` 统一小写用于大小写不敏感去重/白名单匹配；`isValid()` 校验最小长度与有效字符。
- `application.yml` `medical.knowledge.tag-governance`：
  - `enabled=true`、`whitelist-enabled=true`、`max-per-document=8`、`max-name-length=40`、`min-name-length=2`；支持 `TAG_GOVERNANCE_ENABLED/WHITELIST_ENABLED/MAX_PER_DOC` 环境变量与 Nacos 覆盖。
  - `whitelist`：约 110 个规范展示名（人群、来源目录、感染/疫苗/心血管/呼吸/消化内分泌/神经系统、营养、检查指标、剂型药品类别）。白名单为空时不做限制，避免配置缺失导致标签全部丢失。
  - `alias-rules`：14 条 `"别名=规范名"` 字符串规则（如 `儿童药=儿童用药`、`抗真菌药=抗真菌`、`FDA=FDA说明书`、`ICD10=ICD-10`）。**使用字符串列表而非 Map**：Spring Boot 绑定 `Map<String,String>` 会剔除中文键，列表元素中文可正常绑定。
- `CollectorIngestServiceImpl.bindTags`：别名优先映射 → 白名单校验（未命中的标签不建标签，计入审计 `忽略标签=N`）→ 按 `key()` 去重 → 单篇最多 `maxPerDocument` 个。`enabled=false` 时仅保留基础规范化，关闭白名单/别名/上限。
- `TagServiceImpl`：手工新增/修改统一走规范化与大小写不敏感唯一性校验（非法名、重复名拒绝）；新增 `POST /api/v1/knowledge/tag/merge`（`{sourceId,targetId,dryRun}`，迁移关联并去重、删除源标签、写审计 `TAG_MERGE`）。
- 迁移 `V8__tag_name_normalized_index.sql`：`CREATE INDEX IF NOT EXISTS idx_tag_name_lower ON medical_tag (lower(tag_name))`，支撑大小写不敏感查询。

### 19.2 测试与线上验收

- 单测：`TagNameNormalizerTest`、`TagGovernanceServiceTest`、`TagGovernanceBindingTest`、`CollectorIngestServiceTest`；全量 `mvn test` **189/189 通过（4 skipped）**，其中 `TagGovernanceBindingTest` 专门回归中文白名单/别名规则绑定。
- 部署：knowledge-service jar 重建并 healthy，ES/PG 数据未受影响（`docs=392`、`tags=808`、`medical_chunk_read=139` 管理员白名单不变）。
- 线上验收 `node scripts/verify-tag-governance.js` **16/16 PASS**（探针文件与产物自动清理）：
  - 匿名 401、分页/options 上限、手工标签全角空白规范化 + 重复/非法名拒绝、标签合并 dryRun 与执行 + 审计；
  - 采集探针 15 个输入标签经治理精确绑定 8 个规范标签：`FDA说明书 / ICD-10 / WHO EMLc 2025 / 儿童用药 / 抗真菌 / 限盐 / 高血压 / 疫苗`，审计 `标签=8，忽略标签=6`（1 个非白名单 + 5 个超限），未产生非白名单自动标签。
- 注意：雪花 ID 为 19 位，验收脚本须以字符串保存/传递，避免 JS `Number` 精度丢失。

### 19.3 运行与回退

- 调整白名单/别名只需改 Nacos `medical-qa-knowledge-service.yaml` 的 `medical.knowledge.tag-governance.*` 并重启 knowledge-service；临时放宽可将 `TAG_GOVERNANCE_WHITELIST_ENABLED=false` 或 `TAG_GOVERNANCE_ENABLED=false`。
- 存量重复标签用 `POST /knowledge/tag/merge`（先 `dryRun=true` 核对迁移/去重数，再执行）归并；孤儿自动标签由 P1 定时清理或 `POST /knowledge/tag/cleanup-orphans` 处理。

## 20. 标签 P3：极端规模兜底与容量监控（2026-12-27）

在 P0（分页/远程搜索）、P1（定时清理）、P2（白名单/规范治理）之上补齐万级标签场景的渲染、绑定与监控兜底。

### 20.1 变更内容

- 前端 `TagView.vue`：
  - 新增容量概览条（标签总量 / 自动标签 / 孤儿自动标签 / 已打标文档 / 单篇标签峰值与上限）、热门标签 Top 10（点击即按名称筛选）与阈值告警横幅；管理员工具栏增加「清理孤儿」按钮。
  - 接入 `ElTableV2 + ElAutoResizer` 虚拟滚动：`pageSize >= 100` 自动切换或手动打开「虚拟表格」开关，只渲染可视区行；默认 20 条仍走轻量 `el-table` + `DataTableCard`。
- 后端绑定上限：`medical.knowledge.tag-governance.max-document-tags`（默认 20，环境变量 `TAG_GOVERNANCE_MAX_DOCUMENT_TAGS`）约束 `PUT /knowledge/document/{id}/tags`，先去重再判上限，超限返回可读业务错误，审计记录实际标签数。
- 后端容量统计：`GET /knowledge/tag/stats?hotLimit=`（默认 10、上限 50），返回 `totalTags / autoTags / manualTags / orphanAutoTags / taggedDocuments / totalRelations / maxTagsPerDocument / maxDocumentTags / capacityLevel(NORMAL|WARNING|CRITICAL) / alerts / hotTags`。阈值配置项：`warning-tag-count=5000`、`critical-tag-count=20000`、`orphan-warning-count=100`（均支持环境变量覆盖与 Nacos 覆盖）。热度 Top N 由 `MedicalTagMapper.selectHotTags` 一次聚合返回，不拉全表。

### 20.2 测试与线上验收

- 单测新增 `TagGovernanceServiceTest.stats*` 与 `DocumentTagsCapTest`，`Phase2ContractTest` 端点数 38→39；全量 `mvn test` **192/192 通过（4 skipped）**；管理端 `npm run build`（vue-tsc + vite）通过并部署到 `app/admin`。
- 线上验收 `node scripts/verify-tag-p3.js` **14/14 PASS**（探针自动恢复文档标签与审计）：
  - 权限 401、统计与 DB 一致（808 标签 / 1498 关联 / 0 孤儿 / 峰值 9 / 上限 20 / NORMAL）、热度 Top 5 计数正确、hotLimit 上限 50 与精确 3 条；
  - `PUT /document/{id}/tags` 传 21 个标签被拒、传 20 个含重复 ID 去重后正常保存；
  - 新构建 `TagView` chunk 可访问且含 `mqa-virtual-wrap`/虚拟滚动实现。
- 注意：`medical_document_tag.id` 由应用侧雪花算法生成、数据库无默认值；任何手工补关联 SQL 必须显式提供 19 位 ID（验收脚本用 `max(id)+row_number()`）。

## 21. 搜索空白驱动的采集建议（ES 事件落库）

- 用户在小程序 / H5 的全部搜索事件异步写入 ES 独立索引 `medical_search_event-*`（不落 PostgreSQL，不进 `medical_chunk_read`），含 `zero_hit` / `low_hit`、`keyword_clean`、来源与耗时；详见 `docs/es-event-logging.md`。
- 管理端「搜索空白与采集建议」页调用 `GET /knowledge/analytics/search-gaps` 查看近 7/30/90 天高频零命中与低命中词；管理员确认某词值得补充后点「生成采集草稿」，调用 `POST /knowledge/analytics/search-gap/draft`，草稿写入宿主机 `D:/medical-qa/data/collector/suggestions/*.md`。
- **人工闭环**：补全权威资料 → 将草稿移入 `data/collector/inbox` → 走既有采集/审核/ADMIN 发布流程；不会自动采集或自动发布。
