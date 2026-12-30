# 医疗健康知识问答系统 · 本地部署运行手册（启动脚本与配置）

> **★ 启动入口 / START HERE**：双击根目录 **`D:\medical-qa\Docker启动.bat`**（Docker 全栈微服务模式：13 个常驻容器 + 2 个初始化任务——Nacos 注册/配置中心 + Spring Cloud Gateway 网关 8088 + 3 个后端微服务 admin 8081 / mini 8082 / knowledge 8083 + 语义模型 + MinIO + Redis + 静态站 + Elasticsearch 8.17(9200) + Kibana 8.17(5601)）
> 入口：管理后台 `http://localhost:5173/#/login`、小程序 H5 `http://localhost:5174/#/pages/index/index`、网关 `http://localhost:8088`、Nacos 控制台 `http://localhost:8849`、Kibana `http://localhost:5601`。

本目录自包含：JDK 21、Maven 3.9.9（源码构建）、现网后端源码与 Docker 编排、BGE 中文语义模型、PostgreSQL / Redis / MinIO / Elasticsearch / Kibana、Vue3 + TypeScript 管理后台、uni-app 小程序、全部 SQL 迁移、脚本与验收工具；**当前仅使用 Docker 微服务模式**（旧原生便携模式与单体 jar 已移除）。

---

## 1. 快速开始

### 1.1 Docker 微服务模式（Nacos + Gateway + admin/mini/knowledge 三服务 + ES/Kibana，13 个常驻容器）

1. 确认 Docker Desktop 已启动（WSL2 已安装完成；镜像已缓存，后续启动约 1–2 分钟）。
2. 双击 `Docker启动.bat`，按依赖顺序拉起：`nacos → nacos-init（发布 4 份配置）→ knowledge / admin → mini → gateway → admin-web / h5-web`，以及 `postgres / redis / minio / embedding`；另有一条检索支线 `elasticsearch → kibana → es-init（建管道/模板/索引/Data View，一次性任务）`，不阻塞业务链路。
3. 入口（**API 统一走网关 8088**，三个后端服务端口 8081/8082/8083 仅在容器网络内、不对宿主机暴露）：

| 入口 | 地址 | 说明 |
|---|---|---|
| 网关（API 唯一入口） | `http://localhost:8088` | 健康 `http://localhost:8088/api/v1/system/health`；Swagger `http://localhost:8088/swagger-ui.html`（仅 `ADMIN` 登录后，匿名 401） |
| Nacos 控制台 | `http://localhost:8849` | 服务列表（4 个服务）/ 配置管理（`medical-qa-knowledge/mini/admin-service.yaml`、`medical-qa-gateway.yaml`） |
| 管理后台 | `http://localhost:5173/#/login` | 其 `/api` 已由 Nginx 反代到网关 8088 |
| 小程序 H5 | `http://localhost:5174/#/pages/index/index` | 同上 |
| 语义模型 / MinIO | `http://localhost:8090/health` / `http://localhost:9001` | BGE 语义服务（OpenAI 兼容 `/v1/embeddings`，512 维）/ MinIO 控制台（S3 API `http://localhost:9000`） |
| Elasticsearch 8.17 | `http://localhost:9200` | 检索副本 + **RAG 召回引擎**（IK 中文分词 + 医疗词典 + 512 维 kNN）；写别名 `medical_chunk_write`、读别名 `medical_chunk_read`；`.env` 中 `RAG_RETRIEVER=es` 时问答召回走 ES 双路（BM25+kNN）并回查 PG 白名单视图，PG 仍是唯一真源；ES 故障自动回退 pgvector |
| Kibana 8.17 | `http://localhost:5601` | 中文界面（`KIBANA_I18N_LOCALE=zh-CN`），打开即进 Discover，Data View `medical_chunk_read` 已自动创建（无需登录） |

4. **后端拆分为三个微服务**（源码在 `D:\git\medical-qa\medical-ai`，IDEA 标准 Maven 六模块：`medical-ai-common` / `medical-ai-entity` / `medical-ai-dubbo` + admin/mini/knowledge 三个服务；jar 为 `app\medical-ai-*-service-1.0.0.jar`，运行服务名仍为 `medical-qa-*-service`；均只 `expose`、不映射宿主机）：

| 微服务（Nacos 服务名） | 端口 | 只提供 | 网关路由路径 |
|---|---|---|---|
| `medical-qa-admin-service` | 8081 | 登录 / 登出 / 当前用户、系统健康与信息、管理员初始化、管理端反馈审核列表 | `/api/v1/auth/**`、`/api/v1/system/**`、`/api/v1/ai/feedback/list`、Swagger 文档（系统信息与文档仅 `ADMIN`） |
| `medical-qa-mini-service` | 8082 | 小程序 AI 问答、会话历史、反馈提交、输入/输出安全审核、LLM 调用 | `/api/v1/ai/**`（除 `feedback/list`） |
| `medical-qa-knowledge-service` | 8083 + Dubbo 20883 | 知识库文档/分类/标签/切片/审核/发布/向量化/Embedding/混合检索与重排，另通过 **Dubbo** 暴露召回服务 `KnowledgeRetrievalDubboService`（契约在 `medical-ai-dubbo`） | `/api/v1/knowledge/**`（含公开只读） |

   调用与数据边界：`mini-service` 通过 **Apache Dubbo 3.3.8**（`@DubboReference`，dubbo 协议，knowledge 端口 20883 / mini 占位 20882，Nacos 注册中心接口级注册 `providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai`，timeout=10s / retries=0 / check=false）调用 `knowledge-service` 的 `KnowledgeRetrievalDubboService`（契约维护在 `medical-ai-dubbo`，原 `/internal/rag/retrieve` HTTP 接口已移除）；召回异常自动降级为空上下文。自身完成 Prompt、大模型调用、安全审核与会话落库；三个服务共用 PostgreSQL 实例但按域分表（`sys_user/sys_role`→admin，`qa_session/qa_message/qa_reference/qa_feedback`→mini（admin 只读 `qa_feedback`），知识库表 + `sys_audit_log`→knowledge）；实体/DTO/VO 全部集中在 `medical-ai-entity` 模块供各服务依赖。三者各自用 Redis 共享令牌 `medical:auth:token:<token>` 校验（admin 写令牌，mini/knowledge 只读），`@RequireRole` 仍保留作二次校验。设计细节见 `docs/medical-ai-modules-dubbo.md` 与 `docs/backend-service-split.md`。
5. **登录保护与权限校验（网关层 · 最小放行白名单，防模块内容泄露）**：白名单只放行 C 端小程序/H5 内容接口与知识库对外公开只读接口——不限方法（`gateway.auth.permit-paths`）仅 `/api/v1/auth/login`、`/api/v1/system/health`；方法级（`gateway.auth.permit-rules`，路径 + HTTP 方法同时命中才免登录）为 `POST /api/v1/ai/chat`、`GET /api/v1/ai/history`、`GET|DELETE /api/v1/ai/session/**`、`POST|GET /api/v1/ai/feedback`、`GET /api/v1/knowledge/public/**`。其余请求必须携带 `Authorization: Bearer <token>`；令牌由 admin-service 登录写入 Redis（`medical:auth:token:<token>`，TTL 7200s），网关读取校验（fail-closed），缺失/失效返回 `code=401`，角色不满足返回 `code=403`。知识库管理端 GET 仅 `ADMIN / REVIEWER`、写仅 `ADMIN`，管理端反馈列表仅 `ADMIN`；系统信息 `/api/v1/system/info`、Swagger 接口文档（`/swagger-ui/**`、`/v3/api-docs/**` 等）、AI 非白名单接口均收紧为仅 `ADMIN`（`REVIEWER/USER` 403、匿名 401）；网关自身 actuator 只暴露 `/actuator/health` 且 `show-details: never`。
6. **配置托管在 Nacos**：`nacos-config/medical-qa-knowledge-service.yaml`、`medical-qa-mini-service.yaml`、`medical-qa-admin-service.yaml`（三个服务各自配置）与 `nacos-config/medical-qa-gateway.yaml`（4 条路由、最小放行白名单 `permit-paths`/`permit-rules`、角色规则）由一次性容器 `nacos-init` 自动发布；修改后在 Nacos 控制台直接编辑发布即可生效，容器重建后由 `nacos-init` 重新发布。
7. 全新空卷可执行 `node scripts/seed-docker-knowledge.js` 导入 3 篇联调样例知识文档并完成 512 维向量化。详细编排说明见 `deploy/docker/README.md`。

---

## 2. 启动脚本清单（部署根目录）

### 2.1 Docker 模式脚本

| 脚本 | 运行方式 | 作用 |
|---|---|---|
| `Docker安装WSL.bat` | **右键管理员** | 修复 `wsl is not installed`，执行 `wsl --install --web-download` + 设为 WSL2 默认版本 |
| `Docker安装.bat` | **右键管理员** | 启用 WSL/虚拟机平台并安装启动 Docker Desktop |
| **`Docker启动.bat`** ★ | 双击 | 在 `deploy\docker` 执行 `docker compose up -d --build` 拉起 13 个常驻容器 + `nacos-init` / `es-init` 两个一次性初始化（Nacos、Gateway、三个后端微服务、Elasticsearch + Kibana） |
| `Docker停止.bat` | 双击 | `docker compose down`，保留 `postgres-data` / `minio-data` 等数据卷 |
| `Docker状态.bat` | 双击 | `docker compose ps` + 访问入口与日志命令提示 |
| `Docker健康检查.bat` | 双击 | 13 个容器（含 nacos / gateway / knowledge / mini / admin / es / kibana）逐项 `healthy` 判定、经网关 8088 的 `/api/v1/system/health` 探活、9 个入口 HTTP 状态码 |
| `node scripts\es-import.js --from-db` | 命令行 | 把 PostgreSQL 白名单切片的合规知识（含 512 维向量，当前 1682 条 = 原始 139 + 数据采集 1543：基础语料 22 篇 88 切片 + 扩展语料 68 篇 265 切片 + 儿童专题 291 篇 1190 切片）幂等导入 ES 写别名，导入即可搜；`--file xxx.ndjson [--embed]` 可导入自定义 NDJSON |
| `node scripts\es-init.js` | 命令行 | 幂等刷新 ES ingest pipeline / 索引模板 / 索引读写别名 / Kibana Data View（容器 `es-init` 已自动执行） |
| `node scripts\verify-es.js` | 命令行 | ES + Kibana 专项验收（32 项：IK 医疗词典分词、管道清洗与 content 必填校验、样例与真实库导入、关键词与 kNN 命中、合规过滤一致、Kibana Data View、样例清理） |
| `node scripts\verify-es-rag.js` | 命令行 | **ES RAG 召回专项验收**（32 项：`retriever=es`、双路召回与分数归一、关键词命中、合规回查闸门（假副本/sample 丢弃）、事件同步（发布+回填→写入、下线→删除）、手动补偿与幂等、定时补偿、延迟、停 ES 自动回退 pgvector 与重启恢复、端到端 `/ai/chat`） |
| `node scripts\verify-collector.js` | 命令行 | **数据采集专项验收**（29 项：采集状态配置、全源采集与幂等、入库质量（90 篇/353 切片/审核/标签/审计/向量化）、ES=PG 一致、3 题检索命中采集知识、`/ai/chat` 引用、投稿箱新增→采集→标签→切片→幂等→ES 命中→下线删除清理、未知数据源业务错误） |
| `node scripts\import-pediatric-inbox.js` | 命令行 | 儿童疾病/儿童用药专题语料写入投稿箱（默认第一批 `pediatric-2026-12-26.json` 24 条；`--corpus` 指定第二批 `pediatric-drugs-2-2026-12-26.json` 14 条、第三批 `pediatric-drugs-3-2026-12-26.json` 16 条、第四批 `pediatric-drugs-4-2026-12-26.json` 18 条或第五批 `pediatric-fda-drugs-2026-12-26.json` 102 条（FDA 说明书儿童用药要点）；`--check` 核对 inbox/archive，`--archive` 按语料名归档已入库文件） |
| `node scripts\run-collector-inbox.js` | 命令行 | 管理员登录经网关触发 `POST /api/v1/knowledge/collector/run {source:"inbox", autoPublish:true}`，打印 fetched/inserted/chunks/published/vectorized 汇总（`--no-publish` 仅入库待审） |
| `node scripts\verify-pediatric-recall.js` | 命令行 | **儿童专题语料召回抽查**（68 题：前四批 53 题 + 第五批 FDA 说明书 15 题，经网关 `GET /api/v1/knowledge/rag/search` 断言 Top5 命中新语料） |
| `node scripts\init-nacos-config.js` | 命令行 | 手工把 `nacos-config\*.yaml` 发布到 Nacos 并回读校验（容器 `nacos-init` 已自动执行，幂等可重跑） |
| `node scripts\verify-gateway-auth.js` | 命令行 | 网关鉴权与 Nacos 专项验收（44 项：4 份配置/4 个服务注册/方法级白名单/401/403/mini→knowledge Dubbo 召回/系统信息与接口文档仅 ADMIN/登出失效/4 个后端端口不暴露） |
| `node scripts\verify-rate-limit-circuit-breaker.js` | 命令行 | **网关限流与熔断实测**（11 项：429 精确计数/分组隔离/令牌恢复/IP 隔离、停 admin 故障注入 503 降级、熔断状态机日志采集、恢复后半开闭合；约 40s，自动恢复容器与 Nacos 配置；`ONLY_CIRCUIT=1` 仅跑熔断） |
| `scripts\setup-tailscale-access.bat` | **右键管理员** | **公网/远程访问（Tailscale 组网）**：一键 `winget` 安装 Tailscale → `tailscale up` 浏览器登录 → 打印本机 `100.x.y.z` 与团队访问地址（`http://100.x.y.z:5173` / `:5174` / `:8088`）；无域名/公网 IP/云服务器也可用，不开入站端口；登录后开机自启，无需保持窗口 |
| `node scripts\verify-tailscale-access.js` | 命令行 | **Tailscale 组网入口验证**（6 项：5173 管理端页面、5174 H5 页面、5173 Nginx 反代 `/api`、8088 健康检查、`/api/v1/system/info` 匿名仍被网关 401 拦截） |

> 公网访问方案说明与安全收敛（中间件端口改 `127.0.0.1`）见 `docs/local-public-access-plan.md`。

---

## 3. 配置文件说明

| 文件 | 所属模式 | 作用 |
|---|---|---|
| `config/deploy.json` | 历史 | 原原生模式配置源（路径/端口/数据库/模型/MinIO/大模型参数）；原生模式已移除，部分运维/验收脚本仍读取其中的端口与账号 |
| `config/env.bat` | 历史 | 原原生模式环境变量脚本（部分路径已随便携版 Python/PostgreSQL 移除，保留作参考） |
| `config/settings.xml` | 构建 | Maven `settings.xml`，配置阿里云 central 镜像，便于重新构建 jar |
| `deploy/docker/.env` | Docker | 13 容器全部可调参数（含 `PORT_GATEWAY/PORT_NACOS*`、`NACOS_*`、`SERVICE_JAVA_OPTS`、DS/模型/采集开关）；副本模板为 `.env.example` |
| `deploy/docker/nginx/admin.conf`、`h5.conf` | Docker | `/api` 反向代理到网关 `gateway:8088`、SPA 路由回退、gzip、50 MB 上传上限 |
| `app/embedding-service/` + `app/models/bge-small-zh/` | 两者 | BGE `BAAI/bge-small-zh-v1.5` ONNX 本地语义服务，512 维，完全离线 |
| `nacos-config/medical-qa-knowledge-service.yaml` | Docker | **Nacos 托管**的知识库服务配置（数据源/Redis/Embedding/RAG/知识库上传与 MinIO/向量化/日志） |
| `nacos-config/medical-qa-mini-service.yaml` | Docker | **Nacos 托管**的小程序服务配置（数据源/Redis/大模型/QA/安全关键词/召回地址/日志） |
| `nacos-config/medical-qa-admin-service.yaml` | Docker | **Nacos 托管**的管理后台服务配置（数据源/Redis/令牌 TTL/管理员初始化/日志） |
| `nacos-config/medical-qa-gateway.yaml` | Docker | **Nacos 托管**的网关配置（4 条路由到 admin/mini/knowledge、最小放行白名单 `permit-paths` + 方法级 `permit-rules`、角色权限规则、CORS、Redis 令牌读取） |
| `sql/init.sql`、`sql/migration/V1~V4` | Docker | 建表与迁移，最终向量列 `vector(512)` + HNSW；V4 为 `qa_message` 增 `prompt_tokens/completion_tokens/total_tokens/model`（新库 `init.sql` 已含，旧库手工执行） |

### 3.1 `config/deploy.json`（历史配置说明）

`config/deploy.json` 原为原生模式 `launcher.py` 的配置源（含 `ports`/`database`/`embedding`/`rag`/`minio`/`chat`/`java_opts`），原生模式与 `launcher.py` 已移除。当前 Docker 模式下配置以 `deploy/docker/.env`（端口/凭据/开关）+ `nacos-config/*.yaml`（服务配置）为准；`deploy.json` 仅保留给部分运维/验收脚本读取基础端口与账号信息。

### 3.2 `deploy/docker/.env` 主要变量

- `PORT_*`：宿主映射端口，默认与 `deploy.json` 一致。
- `DB_NAME` / `DB_USER` / `DB_PASSWORD`：仅首次初始化空 `postgres-data` 卷时生效。
- `EMBEDDING_*`：`openai-compatible` + `512` + `BAAI/bge-small-zh-v1.5`，**必须与 V3 列类型一致**，换模型需同步迁移并全量重建。
- `AI_*`：第四阶段真实大模型配置，默认 `mock`（离线模板问答）；切换真实模型见 `deploy/docker/README.md` 第 5 节。
- `RAG_RETRIEVER` / `ES_URL` / `ES_SYNC_ENABLED`：默认 `es` / 容器内 `http://elasticsearch:9200` / `true`（ES 双路召回 + 事件/定时补偿同步；改回 `pgvector` 并重启 knowledge 即一键回退，`ES_FALLBACK` 默认 `pgvector` 用于 ES 故障自动降级）。
- `MINIO_*` / `KNOWLEDGE_STORAGE`：默认 `minio` + `medical-knowledge` 桶；改 `local` 可回退本地卷 `knowledge-data`。
- `COLLECTOR_ENABLED` / `COLLECTOR_AUTO_PUBLISH` / `COLLECTOR_SCHEDULED_AUTO_PUBLISH` / `COLLECTOR_CRON` / `COLLECTOR_INBOX_DIR`：医疗数据采集后台服务，默认 `true` / `true` / `true` / `0 0 * * * *` / 容器内 `/app/data/collector/inbox`（宿主机 `data\collector\inbox` 挂载）。**当前 `.env`：`COLLECTOR_AUTO_PUBLISH=false` + `COLLECTOR_SCHEDULED_AUTO_PUBLISH=true`** —— 定时采集（每小时整点）自动审核发布、无需等审核，入库即写 ES 可搜；手动接口 `POST /collector/run` 默认落 `PENDING + DRAFT` 待人工审核（请求体可传 `autoPublish:true` 覆盖）。`COLLECTOR_ENABLED=false` 可整体关闭调度与接口。
- `PORT_GATEWAY` / `PORT_NACOS` / `PORT_NACOS_GRPC` / `PORT_NACOS_CONSOLE`：网关 8088、Nacos API 8848 / 客户端 gRPC 9848 / 控制台 8849（容器内 8080）；后端 8080 不再映射宿主机。
- `NACOS_GROUP`（默认 `DEFAULT_GROUP`）、`NACOS_AUTH_ENABLE`（默认 `false`）、`NACOS_AUTH_TOKEN`、`NACOS_AUTH_IDENTITY_KEY`、`NACOS_AUTH_IDENTITY_VALUE`：Nacos 3.x 即使关闭鉴权也强制校验后三项，缺失会以退出码 255 反复重启。
- `PIP_INDEX_URL`：构建语义服务镜像时的 pip 源（默认阿里云）。
- `JAVA_OPTS`：默认 `-Xms256m -Xmx1024m`。

---

## 4. 服务与端口对照

| 服务 | 端口 | Docker 容器 / 实现 | 日志 / 数据 |
|---|---|---|---|
| Nacos 3.0.3 | 8848 API / 9848 gRPC / 8849 控制台 | `nacos` 容器（`MODE=standalone`，Derby） | `nacos-data` / `nacos-logs` 卷，`docker compose logs nacos` |
| Spring Cloud Gateway | **8088** | `gateway` 容器（本地镜像 `medical-qa-gateway:1.0.0`） | `docker compose logs gateway` |
| 管理后台服务 admin-service | 8081（仅容器内） | `medical-qa-admin-service` 容器 | `docker compose logs medical-qa-admin-service` |
| 小程序服务 mini-service | 8082（仅容器内） | `medical-qa-mini-service` 容器 | `docker compose logs medical-qa-mini-service` |
| 知识库服务 knowledge-service | 8083（仅容器内）+ Dubbo 20883 | `medical-qa-knowledge-service` 容器 | `docker compose logs medical-qa-knowledge-service` |
| PostgreSQL 16 + pgvector | 5432 | `postgres-data` 卷 | `docker compose logs postgres` |
| Redis 7（缓存 + 共享登录令牌） | 6379 | `redis-data` 卷 | `docker compose logs redis` |
| MinIO S3 API / Console | 9000 / 9001 | `minio-data` 卷 | `docker compose logs minio` |
| BGE 语义服务 | 8090 | 本地镜像 `medical-qa-embedding:1.0.0`（`app/embedding-service` + `app/models/bge-small-zh`） | `docker compose logs embedding` |
| Elasticsearch 8.17 / Kibana 8.17 | 9200 / 5601 | `medical-qa-es` / `medical-qa-kibana` 容器 | `docker compose logs elasticsearch` / `kibana` |
| Vue3 + TypeScript 管理后台 | 5173 | `nginx:1.27-alpine`（挂载 `app/admin`，`/api` → `gateway:8088`） | `docker compose logs medical-qa-admin-web` |
| uni-app 小程序 H5 | 5174 | `nginx:1.27-alpine`（挂载 `app/h5`，`/api` → `gateway:8088`） | `docker compose logs medical-qa-h5-web` |

管理后台与 H5 的 `/api` 统一经 Nginx 反代到网关 8088 进入；旧单体 8080、`web_server.py` 静态站与原生便携进程已移除。

---

## 5. 数据库与知识库初始化

Docker 空卷按文件名顺序执行（与本地完全一致）：

`sql/init.sql → V2__phase2_knowledge_management.sql → V1__pgvector_embedding.sql → V3__embedding_semantic_512.sql`

最终向量列为 `vector(512)` + HNSW 索引；后端 `medical.rag.vectorization.on-startup=true` 自动扫描回填待向量化切片。

知识库原始文档默认存 MinIO（`minio://medical-knowledge/yyyyMM/<sha256>.<ext>`），兼容历史本地路径；本地与 MinIO 之间可用 `scripts/migrate-files-to-minio.js` 迁移。Docker 空卷初始化可运行 `scripts/seed-docker-knowledge.js`（幂等，上传 3 篇样例、审核发布并全量回填向量）。

---

## 6. 常用运维与验收

```bat
:: Docker 模式（在 D:\medical-qa\deploy\docker 下）
docker compose ps
docker compose logs -f --tail=100
docker compose logs -f medical-qa-knowledge-service
docker compose logs -f medical-qa-mini-service
docker compose logs -f medical-qa-admin-service
docker compose restart medical-qa-mini-service
docker compose down
```

验收脚本（需服务已启动）：

| 脚本 | 覆盖 | 最近结果 |
|---|---|---|
| `scripts/verify-gateway-auth.js` | **微服务专项**：4 份 Nacos 配置、4 个服务注册健康、方法级白名单（小程序/知识库公开接口免登录，`GET /ai/chat` 非白名单方法 401）、401/403 角色权限（`/system/info`、`/v3/api-docs` 匿名 401、REVIEWER/USER 403、ADMIN 200）、mini→knowledge Dubbo 召回、Redis 共享令牌、登出失效、8081/8082/8083/8080 不暴露 | 43 PASS / 1 FAIL（仅未配 DeepSeek API Key 的 `/ai/chat` 引用项；配置后 44/44） |
| `scripts/verify-deployment.js` | 部署全链路、端口、接口、进程（经网关 8088，Docker 13 容器） | 37 PASS / 1 FAIL（仅未配 DeepSeek API Key 的 `/ai/chat` 引用项） |
| `scripts/verify-es.js` | **ES/Kibana 专项**：容器 healthy、es-init 成功、IK+医疗词典分词、pipeline/模板/索引/读写别名/mapping、管道清洗与 `content` 必填校验、样例导入、关键词与 kNN 命中、索引仅含合规切片、ES 计数与 PG 白名单一致（当前 492）、样例清理、Kibana available + Data View | 32 PASS / 0 FAIL |
| `scripts/verify-es-rag.js` | **ES RAG 召回专项**：`sync-status`（retriever=es/同步开启）、语义题 Top3 打分明细与分数归一、关键词题命中、ES 假副本（数字+sample）回查丢弃、发布+回填后 ES 自动写入 3 条与下线后清 0、人工删切片后补偿恢复（+多余副本清理）且二次补偿幂等、P50=23ms、停 ES 自动回退 pgvector 与重启恢复、ES=492=PG、`/ai/chat` refs=3 | 32 PASS / 0 FAIL |
| `scripts/verify-collector.js` | **医疗数据采集专项**：采集状态与配置、全源采集（90 条 = 基础 22 + 扩展 68）与重复幂等、入库质量（90 篇/353 切片/章节上下文/审核/标签/审计/353 向量化）、ES 492=PG、3 题 RAG Top1 命中采集知识且 `retriever=es`、`/ai/chat` references 含痛风、投稿箱新增→采集→标签→切片→幂等→ES 命中→下线删除清理、未知数据源 1001 且不污染 `lastResult` | 29 PASS / 0 FAIL |
| `scripts/verify-pediatric-recall.js` | **儿童专题语料召回**：94 题（第一～四批 53 题 + 第五批 15 题 + 第六批 openFDA 剩余通用名 26 题）经网关真实检索 Top5 命中儿童专题 291 篇语料，**94/94 PASS**（Top1 83、Top2 8、Top3 3；PG=ES=1682） | 94 PASS / 0 FAIL |
| `scripts/verify-catalog-recall.js` | **词表/目录类语料召回**：12 题覆盖 NMPA 本位码、ICD-10 编码与 WHO EMLc 2025 目录 25 篇，经网关真实检索 Top5 命中，**12/12 PASS**（PG=ES=1682） | 12 PASS / 0 FAIL |
| `scripts/verify-rate-limit-circuit-breaker.js` | **网关限流与熔断实测**：admin 组 90 并发精确 `200×60+429×30`、429 统一 JSON/响应头、knowledge 分组隔离、2.2s 令牌恢复、ai 组 35 并发 `200×20+429×15`、`X-Real-IP` 维度隔离；停 `medical-qa-admin-service` 后 14 次全 503 统一降级（熔断后 4~8ms），状态机 CLOSED→OPEN→HALF_OPEN→CLOSED，恢复后 5/5 终检 200；数据写入 `reports/gateway-resilience-*.json` | 11 PASS / 0 FAIL |
| `scripts/verify-phase4.js` | 第四阶段会话历史、反馈、消息 ID | 16 PASS / 0 FAIL |
| `scripts/verify-minio.js` | S3 HEAD、上传读回、审核发布、向量回填 | 13 PASS / 0 FAIL |
| `mvn test` / `package`（`medical-ai` 六模块） | **130 项运行 / 0 失败（4 跳过）**：common 6 + dubbo 3（契约）+ admin 10（含 4 项 Docker 集成默认跳过）+ mini 23 + knowledge 88（含 EsQueryBuilder 4 / EsHybridSearchService 15 / EsIndexService 10 / EsSyncService 11 / 采集 BuiltinCatalog 3 + Inbox 3 + HttpJson 4 + CollectorIngest 8 + CollectorService 11）；网关鉴权规则单测 8 项（含方法级白名单 `permit-rules`） | 全部通过 |

---

## 7. 常见问题与已知限制

1. **Docker 报 `wsl is not installed`**：右键管理员运行 `Docker安装WSL.bat`，重启后再启动 Docker Desktop（WSL2 已安装完成）。
2. **Docker Hub 拉镜像超时**：compose 与两个 Dockerfile 已统一改用华为云 DDN 镜像代理 `swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/`，pip 走阿里云源；已在本机实机完成全栈构建与验收，后续直接双击 `Docker启动.bat` 即可。
3. **宿主端口被占用**：修改 `.env` 的 `PORT_*` 后执行 `docker compose up -d` 重建容器。
4. **旧原生模式资料**：`docs/` 中的历史设计文档可能仍提及 `一键启动.bat` / `launcher.py` / 单体 8080，均为已移除的历史方案，现网以本文档 Docker 微服务模式为准。
5. **模型维度**：更换语义模型必须同步调整 V3 迁移与 `embedding.dimension`，并执行全量重建 `POST /api/v1/knowledge/vectorization/reindex`。
6. **Nacos / 网关鉴权排障**：Nacos 3.x 强制要求 `NACOS_AUTH_TOKEN` 等变量、健康端点与 v1/v2 旧接口已变更、401/403 对应关系等，见 `docs/microservice-nacos-gateway.md` 第 10 节。
7. **业务侧待补**：真实权威医学知识库文档、真实大模型 API Key、微信小程序 AppID 与 HTTPS 域名。
8. **三服务与 Dubbo 注意**：跨模块调用统一走 Dubbo（Nacos 注册中心，接口级注册 `providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai`；knowledge Dubbo 20883、mini 20882，仅容器内 `expose`），不再提供 `/internal/**` HTTP 接口；knowledge 不可用时 mini 自动降级为「资料不足」（不伪造引用），恢复后自动回升。`dubbo-nacos-spring-boot-starter` 自带 nacos-client 2.5.2 已排除，统一复用 SCA 的 3.0.3；未导入 `dubbo-bom`（避免其把 Spring 6 覆盖成 Spring 5）。当前仅保留 Docker 微服务模式，旧单体 8080 与原生便携模式已移除。

---

## 8. 目录速查与延伸文档

```text
D:\medical-qa\
├── Docker安装WSL.bat / Docker安装.bat / Docker启动.bat / Docker停止.bat / Docker状态.bat / Docker健康检查.bat
├── README.md                 ← 本手册（启动脚本 + 配置总览）
├── bin\                      ← jdk-21 / maven-3.9.9（源码构建用；便携版 PostgreSQL/Python/MinIO 已移除）
├── config\                   ← deploy.json（历史配置）/ env.bat（历史）/ settings.xml
├── app\                      ← 微服务 jar / embedding-service / models / admin / h5（已部署静态站）
├── data\                     ← postgres / minio / knowledge / collector\inbox（采集投稿箱）/ logs / pids
├── deploy\docker\            ← docker-compose.yml / .env / Dockerfile* / nginx\ / README.md
├── nacos-config\             ← Nacos 托管配置（knowledge/mini/admin-service.yaml + gateway.yaml）
├── sql\                      ← init.sql + migration\V1~V4
├── scripts\                  ← 迁移与验收脚本
├── reports\                  ← 压测与召回评测报告（保留 latest 与关键报告）
├── medical-qa-admin\         ← Vue3 + TypeScript 管理端源码（部署产物在 app\admin）
├── medical-qa-miniprogram\   ← uni-app 小程序源码（H5 产物在 app\h5；mp-weixin 在 dist\build\mp-weixin）
├── medical-ai\               ← 现网后端完整源码参考副本（最新，与 D:\git\medical-qa 同步），内含：
│   ├── pom.xml + medical-ai-{common,entity,dubbo,admin-service,mini-service,knowledge-service}（微服务六模块）
│   ├── medical-qa-gateway\   ← 网关源码（8088：路由转发 / 登录鉴权 / 角色白名单）
│   └── embedding-service\    ← Python 语义向量服务源码（8090，bge-small-zh-v1.5）
└── docs\                     ← 详细设计与接口文档
```

> 源码说明：`medical-ai\` 是 `D:\git\medical-qa` 的只读参考副本（已排除 `target`、`.idea` 等），已归并现网所需的微服务六模块、网关与 embedding-service；修改代码请在开发仓库 `D:\git\medical-qa` 编译，再把新 jar 同步到 `app\` 并重建容器（`medical-ai\` 内修改不会生效）。

延伸文档：`docs/PROJECT-README.md`（项目总览）、`docs/deployment.md`（Docker 微服务部署速查）、`docs/minio-storage.md`、`docs/architecture.md`（当前架构）、`docs/api-documentation.md`（当前 API 文档）、`docs/admin.md`（管理端）、`docs/miniprogram.md`、`docs/phase4-ai-qa-design.md`、`docs/phase3-rag-design.md`、`docs/phase2-api-design.md`、`docs/phase2-database-design.md`、`docs/authoritative-knowledge-catalog.md`（RAG 权威资料清单）、`docs/microservice-nacos-gateway.md`（Nacos + Gateway 网关鉴权设计）、`docs/backend-service-split.md`（后端三服务拆分设计）、`docs/medical-ai-modules-dubbo.md`（medical-ai 六模块布局 + 实体模块 + Dubbo 跨模块调用设计）、`docs/elasticsearch-kibana.md`（ES + Kibana 部署与导入）、`docs/es-rag-retriever-plan.md`（EsRetriever 方案与实施结果）、`docs/data-collector.md`（医疗数据采集后台服务设计与验收）、`docs/performance-load-test-report.md`（压测与优化报告）、`docs/gateway-rate-limit-circuit-breaker-test-report.md`（网关限流与熔断测试报告）、`docs/gateway-rate-limit-circuit-breaker-test-guide.md`（限流与熔断测试流程）、`docs/local-public-access-plan.md`（本地部署公网/远程访问方案：Tailscale 组网，含备选方案与安全收敛）、`deploy/docker/README.md`（Docker 编排细节）。
