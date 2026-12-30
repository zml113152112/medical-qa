# Docker 全栈编排（Nacos + Gateway + 三后端微服务 + 本地 BGE 语义模型 + MinIO + 管理后台 + H5 + Elasticsearch + Kibana）

> 推荐入口：双击部署根目录 **`D:\medical-qa\Docker启动.bat`**（带 `【Docker 全栈启动脚本 / START HERE】` 标记）。
> 停止：`Docker停止.bat`；状态：`Docker状态.bat`；微服务专项验收：`node scripts\verify-gateway-auth.js`。
> 详细设计见 `docs\microservice-nacos-gateway.md`（网关/配置托管）、`docs\backend-service-split.md`（三服务拆分）、`docs\medical-ai-modules-dubbo.md`（medical-ai 七模块含网关 + Dubbo 跨模块调用）与 `docs\elasticsearch-kibana.md`（ES 8.17 + IK 医疗词典 + 导入管道 + Kibana）。

## 1. 包含的 13 个常驻服务 + 2 个一次性初始化任务

| 服务 | 镜像 | 宿主端口 | 说明 |
|---|---|---|---|
| `nacos` | `swr.../nacos/nacos-server:v3.0.3` | 8848（HTTP API）/ 9848（gRPC）/ 8849→容器 8080（控制台） | Nacos 3.0.3 单机模式（内嵌 Derby），注册中心 + 配置中心；数据落 `nacos-data`、日志落 `nacos-logs` 卷 |
| `nacos-init` | `node:22-alpine` | — | 一次性任务（`restart: "no"`）：等待 Nacos 就绪后执行 `scripts/init-nacos-config.js`，把 `nacos-config/*.yaml`（4 份）发布到 Nacos 并回读校验（写入后回读有延迟，脚本内置重试）；完成后 `Exited (0)` 属正常 |
| `postgres` | `pgvector/pgvector:pg16` | 5432 | PostgreSQL 16 + pgvector 0.8.7，空卷自动执行 `init.sql → V2 → V1 → V3`，最终列类型 `vector(512)` + HNSW |
| `redis` | `redis:7-alpine` | 6379 | 缓存与异步任务（AOF 持久化）；保存登录令牌 `medical:auth:token:<token>` 供网关与三个服务共享校验 |
| `minio` | `minio/minio:RELEASE.2025-09-07T16-13-09Z` | 9000 / 9001 | 知识库原始文档对象存储（S3 API + 控制台），数据落 `minio-data` 卷 |
| `embedding` | 本地构建 `medical-qa-embedding:1.0.0` | 8090 | `BAAI/bge-small-zh-v1.5` ONNX，512 维，模型已内置于镜像（91 MB），完全离线，OpenAI 兼容 `/v1/embeddings` |
| `medical-qa-knowledge-service` | 本地构建 `medical-qa-knowledge-service:1.0.0`（jar：`app/medical-ai-knowledge-service-1.0.0.jar`） | **不映射宿主机**（`expose 8083` + Dubbo `20883`） | 知识库服务（Maven 模块 `medical-ai-knowledge-service`）：文档/分类/标签/版本/审核/切片/解析任务/向量化/Embedding/混合检索 + **Dubbo 提供方** `KnowledgeRetrievalDubboService`（Nacos 注册中心接口级注册）；配置来自 Nacos `medical-qa-knowledge-service.yaml` |
| `medical-qa-mini-service` | 本地构建 `medical-qa-mini-service:1.0.0`（jar：`app/medical-ai-mini-service-1.0.0.jar`） | **不映射宿主机**（`expose 8082` + Dubbo `20882`） | 小程序服务（Maven 模块 `medical-ai-mini-service`）：AI 问答、会话历史、反馈提交、输入/输出安全审核、LLM 调用；**Dubbo 消费方** `@DubboReference` 调用 `KnowledgeRetrievalDubboService`（timeout=10s / retries=0 / check=false，失败降级为空上下文）；配置来自 Nacos `medical-qa-mini-service.yaml` |
| `medical-qa-admin-service` | 本地构建 `medical-qa-admin-service:1.0.0`（jar：`app/medical-ai-admin-service-1.0.0.jar`） | **不映射宿主机**（`expose 8081`） | 管理后台服务（Maven 模块 `medical-ai-admin-service`）：登录/登出/当前用户、系统健康与信息、管理员初始化、管理端反馈审核列表；写入 Redis 共享令牌；不参与 Dubbo；配置来自 Nacos `medical-qa-admin-service.yaml` |
| `gateway` | 本地构建 `medical-qa-gateway:1.0.0` | 8088 | Spring Cloud Gateway 4.3（WebFlux）：统一 API 入口，登录保护 + 角色权限校验，按路径路由到三个微服务；配置来自 Nacos `medical-qa-gateway.yaml` |
| `admin-web` | `nginx:1.27-alpine` | 5173 | Vue3 管理后台静态产物 + `/api` 反向代理到 `gateway:8088` |
| `h5-web` | `nginx:1.27-alpine` | 5174 | uni-app 小程序 H5 静态产物 + `/api` 反向代理到 `gateway:8088` |
| `elasticsearch` | 本地构建 `medical-qa-es:8.17.0`（`deploy/docker/es/Dockerfile`） | 9200 | ES 8.17.0 单节点 + **IK 中文分词 8.17.0** + 医疗词典 `deploy/docker/es/dict/medical.dic`（63 词）；512 维 `dense_vector`(cosine, HNSW)；数据落 `es-data` 卷；`mem_limit 1536m`、堆 512m；仅本机/内网演示（关闭 security） |
| `kibana` | `docker.elastic.co/kibana/kibana:8.17.0` | 5601 | 与 ES 同版本；`XPACK_SECURITY_ENABLED=false`；Data View `medical_chunk_read` 由 `es-init` 创建，Discover 直接检索；`mem_limit 1792m` |
| `es-init` | `node:22-alpine` | — | 一次性任务（`restart: "no"`）：等 ES 与 Kibana healthy 后执行 `scripts/es-init.js`，幂等创建 `medical_chunk_pipeline` / `medical_chunks_template` / 索引 `medical_chunk_v1` 与读写别名 / Kibana Data View；正常 `Exited (0)`（PASS=9 FAIL=0） |

启动依赖拓扑：`nacos（healthy）→ nacos-init（completed）→ postgres/redis/minio/embedding 就绪 → knowledge-service → mini-service / admin-service → gateway → admin-web / h5-web`。全部常驻服务带 `healthcheck` 与 `restart: unless-stopped`；三个后端服务统一用 `deploy/docker/Dockerfile.service`（build args 指定 jar 与端口），对外仅 `expose`。ES/Kibana 是独立检索支线：`elasticsearch（healthy）→ kibana（healthy）→ es-init（completed）`，不阻塞网关与三个后端服务启动。

数据卷：`postgres-data`、`redis-data`、`minio-data`（知识库原始文档）、`knowledge-data`（本地模式回退目录）、`nacos-data`（Nacos Derby 配置持久化）、`nacos-logs`、`es-data`（ES 索引数据，可重建），`docker compose down` **不会删除数据**。

## 2. 使用步骤

1. 安装并启动 **Docker Desktop**（Windows 11 需启用 WSL2 与虚拟机平台）。若尚未安装，右键管理员运行根目录 `D:\medical-qa\Docker安装.bat`；若 Docker 报 `wsl is not installed`，先右键管理员运行 `D:\medical-qa\Docker安装WSL.bat` 安装 WSL2 内核与默认发行版并重启。
2. 双击 `D:\medical-qa\Docker启动.bat`；或在 `D:\medical-qa\deploy\docker` 下执行：
   ```bat
   docker compose up -d --build
   ```
   启动会创建 `nacos-init` 发布 4 份配置，看到 `nacos-init Exited (0)` 且日志 `[PASS]` 4/4 即配置发布成功；`es-init` 为 `Exited (0)`（`PASS=9 FAIL=0`）即 ES 管道/模板/索引/Data View 就绪。
3. 首次构建需要 3–8 分钟（拉取基础镜像 + 安装 ONNX 运行时 + 打入 91 MB 模型）；三个后端服务与语义服务健康检查约 1–2 分钟完成。
4. 访问（**API 统一走网关 8088**）：
   - 网关（API 唯一入口）`http://localhost:8088`：健康 `http://localhost:8088/api/v1/system/health`，网关自身健康 `http://localhost:8088/actuator/health`（仅返回 `{"status":"UP"}`）；Swagger `http://localhost:8088/swagger-ui.html` 已收紧为仅 `ADMIN` 登录后访问（匿名返回 body `code=401`）
   - Nacos 控制台 `http://localhost:8849`：服务管理（`medical-qa-knowledge-service` / `medical-qa-mini-service` / `medical-qa-admin-service` / `medical-qa-gateway`）、配置管理（4 个 dataId）
   - 管理后台 `http://localhost:5173/#/login`（默认账号见根目录 `README.md`，`/api` 已走网关）
   - 小程序 H5 `http://localhost:5174/#/pages/index/index`
   - 语义模型 `http://localhost:8090/health`；MinIO 控制台 `http://localhost:9001`
   - Elasticsearch `http://localhost:9200`（`/_cluster/health`、`/medical_chunk_read/_search`）；Kibana `http://localhost:5601`（Discover 选 `medical_chunk_read`）
   - 导入真实知识切片到 ES 并立即命中：`node scripts\es-import.js --from-db`（详见 `docs\elasticsearch-kibana.md`）
   - RAG 召回走 ES（默认 `RAG_RETRIEVER=es`）：写路径自动同步 + 每 5 分钟补偿 + 管理接口 `GET /api/v1/knowledge/rag/es/sync-status`（ADMIN/REVIEWER）、`POST .../rag/es/compensate` 与 `.../rag/es/reindex`（ADMIN）；验收 `node scripts\verify-es-rag.js`（详见 `docs\es-rag-retriever-plan.md`）
   - 医疗数据采集后台服务（默认开启，定时 `0 0 * * * *`）：`GET http://localhost:8088/api/v1/knowledge/collector/status`（ADMIN/REVIEWER）、`POST .../collector/run`（ADMIN，body 可空或 `{"source":"inbox","limit":10}`）；投稿箱 `D:\medical-qa\data\collector\inbox`（挂载到容器 `/app/data/collector/inbox`，放入 `.txt/.md` 即被采集，头格式见目录内 `README`）；验收 `node scripts\verify-collector.js`（详见 `docs\data-collector.md`）
5. 常用命令（在 `deploy\docker` 目录）：
   ```bat
   docker compose ps                                         :: 查看状态与健康检查
   docker compose logs -f --tail=100                         :: 跟踪全部日志
   docker compose logs -f medical-qa-knowledge-service       :: 知识库服务
   docker compose logs -f medical-qa-mini-service            :: 小程序服务（问答/召回调用）
   docker compose logs -f medical-qa-admin-service           :: 管理后台服务（登录/系统）
   docker compose logs nacos-init                            :: 配置发布结果
   docker compose logs medical-qa-es                         :: ES 日志（含 IK 词典加载）
   docker compose logs medical-qa-es-init                    :: ES 管道/模板/索引/Data View 初始化结果
   docker compose logs -f --tail=100 medical-qa-kibana       :: Kibana 日志
   docker compose run --rm es-init                           :: 改了 scripts/es/*.json 后幂等刷新管道与模板
   docker compose up -d --force-recreate medical-qa-mini-service
   docker compose down                                       :: 停止并移除容器（保留数据卷）
   ```
6. 重新发布配置（改了 `nacos-config/*.yaml` 或清空 Nacos 卷后）：
   ```bat
   docker compose run --rm nacos-init        :: 重新执行一次性配置发布，自带回读校验（重试等待写入生效）
   ```
   也可在 Nacos 控制台编辑配置并发布：网关路由/权限规则、三个服务的业务配置均支持刷新（端口、数据源等启动期配置需 `--force-recreate` 对应容器生效）。

## 3. 登录保护、权限校验与三服务路由

- **登录**：`POST /api/v1/auth/login` → 网关路由到 `admin-service`（8081）。登录成功后 admin-service 把令牌写入 Redis `medical:auth:token:<token>`（JSON，TTL 由 `token-ttl-seconds` 默认 7200 秒控制），并返回同一令牌。
- **校验**：网关 `AuthGlobalFilter`（order -100）只读 Redis 校验 `Authorization: Bearer <token>`：缺失/不存在/过期 → HTTP 200 + `body.code=401`；Redis 异常 → `code=500`（fail-closed）；角色不足 → `code=403`。通过后先移除客户端伪造的 `X-Auth-User` / `X-Auth-Role` 再注入可信值转发。
- **服务内二次校验**：`knowledge-service` 用 `RedisTokenResolver` 只读令牌 + `@RequireRole`；`mini-service` 同理（当前 C 端接口匿名）；`admin-service` 的 `AuthService` 同时负责登录/登出/内存兜底解析。三者都依赖 `medical-ai-common` 的 `AuthInterceptor`；实体/DTO/VO 统一来自 `medical-ai-entity`。
- **网关路由表**（`medical-qa-gateway.yaml`，按 order 匹配）：

| order | 路由 id | 路径 | 目标服务 |
|---|---|---|---|
| -1 | `medical-qa-admin-feedback` | `/api/v1/ai/feedback/list` | `lb://medical-qa-admin-service`（8081，仅 ADMIN） |
| 0 | `medical-qa-admin-service` | `/api/v1/auth/**`、`/api/v1/system/**`、Swagger 文档路径（系统信息与文档仅 ADMIN） | `lb://medical-qa-admin-service`（8081） |
| 10 | `medical-qa-mini-service` | `/api/v1/ai/**` | `lb://medical-qa-mini-service`（8082） |
| 20 | `medical-qa-knowledge-service` | `/api/v1/knowledge/**` | `lb://medical-qa-knowledge-service`（8083） |

- **跨模块调用（Dubbo）**：`mini-service` → `KnowledgeRetrievalDubboService.retrieve(question, topK)`，契约在 `medical-ai-dubbo`（`com.medical.dubbo.api`，版本 1.0.0 / 分组 `medical-ai` / 超时 10s / 不重试），dubbo 协议，knowledge 监听 20883 并在 Nacos 注册 `providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai`，mini 订阅后直连 `172.18.0.9:20883`；容器网络内直连、不经网关、不映射宿主机，已无 `/internal/**` HTTP 接口。返回重排后的上下文片段，由 mini 组装 Prompt、调用大模型（`AI_PROVIDER`）、做输出安全审核并落库会话；调用异常降级为空上下文。
- **角色规则**（网关层，配置在 `gateway.auth.rules`）：反馈列表 ADMIN；文档审核 ADMIN/REVIEWER；解析任务重试 ADMIN；知识库 GET ADMIN/REVIEWER；知识库 POST/PUT/DELETE ADMIN；系统信息 `/api/v1/system/**` ADMIN；Swagger 接口文档 ADMIN；AI 非白名单接口兜底 ADMIN。
- **白名单（最小放行，方法级）**：`permit-paths` 仅 `/api/v1/auth/login`、`/api/v1/system/health`；`permit-rules` 仅 `POST /api/v1/ai/chat`、`GET /api/v1/ai/history`、`GET|DELETE /api/v1/ai/session/**`、`POST|GET /api/v1/ai/feedback`、`GET /api/v1/knowledge/public/**`；`/api/v1/system/info`、`/v3/api-docs`、Swagger、`/actuator/**` 不再匿名放行（网关自身仅 exposé `/actuator/health` 且不返回明细）。

## 4. 端口与配置

所有可调项集中在同目录 **`.env`**（模板见 `.env.example`）：

- `PORT_*`：宿主映射端口 —— `PORT_POSTGRES=5432`、`PORT_REDIS=6379`、`PORT_MINIO_API=9000`、`PORT_MINIO_CONSOLE=9001`、`PORT_EMBEDDING=8090`、`PORT_GATEWAY=8088`、`PORT_NACOS=8848`、`PORT_NACOS_GRPC=9848`、`PORT_NACOS_CONSOLE=8849`、`PORT_ADMIN=5173`、`PORT_H5=5174`、`PORT_ES=9200`、`PORT_KIBANA=5601`。三个后端服务端口（8081/8082/8083）固定在容器内，不占宿主机端口。
- `ES_VERSION` / `ES_IK_VERSION`（默认 `8.17.0`，ES 与 IK 必须同版本，Kibana 镜像标签复用 `ES_VERSION`）、`ES_JAVA_OPTS`（默认 `-Xms512m -Xmx512m`）、`ES_MEM_LIMIT=1536m`、`KIBANA_MEM_LIMIT=1792m`：ES/Kibana 资源与版本（实测 ES ≈1.1 GiB、Kibana ≈0.54 GiB）。`KIBANA_I18N_LOCALE`（默认 `zh-CN`，compose 注入为 `I18N_LOCALE`，官方镜像映射 `--i18n.locale`，Kibana 界面为简体中文；改 `en` 重建 kibana 即回英文）。
- `RAG_RETRIEVER`（默认 `es`；改 `pgvector` 重启 knowledge 即回退 PG 召回）、`ES_URL`（compose 内固定 `http://elasticsearch:9200`）、`ES_SYNC_ENABLED`（默认 `true`，索引同步开关）、`ES_FALLBACK`（默认 `pgvector`，ES 两路均失败时的降级引擎）。
- `COLLECTOR_ENABLED`（默认 `true`，数据采集总开关）、`COLLECTOR_AUTO_PUBLISH`（默认 `true`，手动接口默认是否自动发布）、`COLLECTOR_SCHEDULED_AUTO_PUBLISH`（默认 `true`，定时采集自动审核发布，忽略 `COLLECTOR_AUTO_PUBLISH=false`）、`COLLECTOR_CRON`（默认 `0 0 * * * *`）、`COLLECTOR_INBOX_DIR`（compose 固定容器内 `/app/data/collector/inbox`，绑定宿主机 `../../data/collector/inbox`）。**当前 `.env`：`COLLECTOR_AUTO_PUBLISH=false` + `COLLECTOR_SCHEDULED_AUTO_PUBLISH=true`** —— 定时采集自动发布即写 ES 可搜；手动接口默认落待审核草稿（body 可传 `autoPublish:true` 覆盖）。外部 HTTP 采集源默认关闭，开启需在 Nacos `medical-qa-knowledge-service.yaml`（或 compose environment）补 `url` 与字段映射。
- `NACOS_GROUP`：配置与发现分组，默认 `DEFAULT_GROUP`；`NACOS_AUTH_ENABLE`、`NACOS_AUTH_TOKEN`（Base64，≥32 字节）、`NACOS_AUTH_IDENTITY_KEY`、`NACOS_AUTH_IDENTITY_VALUE`：Nacos 3.x 启动必填项，即使关闭鉴权也必须提供（否则 `must be set with Base64 String`）。
- `DB_NAME / DB_USER / DB_PASSWORD`：与 `config\deploy.json` 一致（`medical_qa` / 由 `.env` 的 `DB_PASSWORD` 提供），仅首次初始化空数据卷时生效。
- `EMBEDDING_*`：默认 `openai-compatible` + `512` + `BAAI/bge-small-zh-v1.5`，与 V3 列类型严格对应；更换模型维度需同步执行 V3 迁移并全量重建。
- `AI_*`：`mini-service` 使用的大模型配置，默认 `mock`；`AI_PROVIDER` 同时透传给 admin 用于 `/system/info` 展示。
- `KNOWLEDGE_STORAGE`/`MINIO_*`：默认 `minio` + `medical-knowledge` 桶，由 `knowledge-service` 读写；改为 `local` 可回退 `knowledge-data` 卷。
- `QA_SESSION_STORE` / `QA_HISTORY_TURNS`：小程序会话存储（默认 `db`）与历史轮数。
- `SERVICE_JAVA_OPTS`：三个后端服务各自 JVM 参数，默认 `-Xms192m -Xmx384m`；`JAVA_OPTS` 仍用于 gateway。
- `PIP_INDEX_URL`：构建语义服务镜像时的 pip 源。

**配置托管说明**：`nacos-config/` 下 4 份 YAML 是运行期权威配置源（`medical-qa-knowledge-service.yaml`、`medical-qa-mini-service.yaml`、`medical-qa-admin-service.yaml`、`medical-qa-gateway.yaml`），值仍以 `${ENV:默认值}` 占位读取 `.env`/compose 环境变量，因此改 `.env` 依然有效。三个服务各自的 `application.yml` 通过 `spring.config.import: optional:nacos:<service>.yaml` 导入（`!test` profile 文档，单测 profile 关闭，不依赖 Nacos）。

**运行模式**：原生便携模式（`一键启动.bat`）与旧单体 jar 已移除，当前仅以 Docker 微服务模式运行；`verify-gateway-auth.js` 是针对该模式的专项验收。

## 5. 数据库初始化与已有数据导入

`postgres` 的 `/docker-entrypoint-initdb.d/` 按文件名顺序挂载，**仅在 `postgres-data` 卷为空时执行**：

1. `01-init.sql`（`sql/init.sql`）
2. `02-V2__phase2_knowledge_management.sql`
3. `03-V1__pgvector_embedding.sql`
4. `04-V3__embedding_semantic_512.sql`（最终 `vector(512)` + HNSW）

导入已有数据（首次初始化完成后执行）：

```bat
docker compose exec -T postgres pg_dump -U medical_qa -d medical_qa -Fp > D:\medical-qa\data\medical_qa_dump.sql
docker compose exec -T postgres psql -U medical_qa -d medical_qa < D:\medical-qa\data\medical_qa_dump.sql
```

导入后如切片 `embedding_status` 不是 `INDEXED`，调用 `POST http://localhost:8088/api/v1/knowledge/vectorization/reindex`（需 ADMIN 令牌，路由到 knowledge-service）触发全量重建。

## 6. 真实大模型（DeepSeek）

现网默认 `AI_PROVIDER=deepseek`、`AI_BASE_URL=https://api.deepseek.com/v1`、`AI_MODEL=deepseek-chat`；`DeepSeekModelProvider` 解析真实 `usage` 并落库到 `qa_message`，管理端「Token 统计」优先显示真实用量。

**配置 API Key（二选一）**：
1. **Nacos（推荐）**：在 `medical-qa-mini-service.yaml` 把 `api-key: ${AI_API_KEY:}` 改为 `api-key: sk-你的DeepSeek密钥`，然后 `docker restart medical-qa-mini-service`。`scripts/init-nacos-config.js` 会自动保留该行，重发配置不会覆盖密钥。
2. **`.env`**：填 `AI_API_KEY=sk-...`（会覆盖 Nacos 中的 `${AI_API_KEY:}` 占位符，切勿提交到版本库），再 `docker compose up -d --force-recreate medical-qa-mini-service`。

未配置密钥时 `/api/v1/ai/chat` 返回 `5001` 并提示在 Nacos 设置 `medical.ai.openai.api-key`；回答经过输入脱敏/拒答、Prompt 约束、`MedicalSafetyGuard.checkOutput` 三层医疗安全审核。切本地 Ollama 可设 `AI_PROVIDER=openai-compatible`、`AI_BASE_URL=http://host.docker.internal:11434/v1`、`AI_MODEL=qwen2.5:3b`（已配置 `extra_hosts`）。

## 7. 交付物与静态校验

- `docker-compose.yml`：13 个常驻服务 + `nacos-init` / `es-init` 两个一次性任务的微服务全栈编排。
- `es/Dockerfile`：ES 8.17.0 + IK 8.17.0 插件 + 医疗词典（`es/IKAnalyzer.cfg.xml` 指向 `es/dict/medical.dic`）；`../../scripts/es-init.js` / `es-import.js` / `verify-es.js` / `verify-es-rag.js` 与 `../../scripts/es/*.json`（管道/模板）。
- `../../scripts/verify-collector.js`：医疗数据采集专项验收（29 项，覆盖采集→入库→向量化→ES 可搜→投稿箱全链路）；`../../data/collector/inbox/`：投稿箱目录（内有 `README` 说明文件格式）。
- `Dockerfile.service`：三个后端微服务通用镜像（`JAR_FILE`/`SERVICE_PORT` 构建参数，jar 来自 `app/medical-ai-{knowledge,mini,admin}-service-1.0.0.jar`）；`Dockerfile.gateway`：网关镜像；`Dockerfile.embedding`：语义服务镜像。
- `nginx/admin.conf`、`nginx/h5.conf`：`/api` 反代到 `gateway:8088` + SPA 回退 + gzip + 50 MB 上传上限。
- `../../nacos-config/`：4 份 Nacos 配置源文件；`../../scripts/init-nacos-config.js`：发布 + 回读校验（带重试）；`../../scripts/verify-gateway-auth.js`：44 项专项验收。
- `.env` / `.env.example`：环境变量与模板（含 `SERVICE_JAVA_OPTS`、`NACOS_*`、`PORT_GATEWAY`、`PORT_NACOS*`）。

> **已在本机实机构建并通过验收（2026-12-25 含 ES/Kibana 版）**：13 个常驻容器全部 `Up (healthy)`，`nacos-init` 为 `Exited (0)` 且 4/4 配置回读一致（含 dubbo 段）；Nacos 中 `medical-qa-knowledge-service`(172.18.0.9:8083 + Dubbo 20883)、`medical-qa-mini-service`(172.18.0.12:8082 + Dubbo 20882)、`medical-qa-admin-service`(172.18.0.11:8081)、`medical-qa-gateway`(172.18.0.10:8088) 注册健康；Dubbo 服务 `providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai` 已注册且 mini 已发现 Invoker `172.18.0.9:20883`。验收结果（2026-12-25 白名单收紧后复跑）：`verify-gateway-auth.js` 44 PASS（含 `/ai/chat` 返回 3 条知识引用证明 mini→knowledge Dubbo 召回生效；方法级白名单 `GET /ai/history` 200、`GET /ai/session/{id}` 到达后端；`GET /ai/chat` 401；`/api/v1/system/info` 与 `/v3/api-docs` 匿名 401、ADMIN 200、REVIEWER/USER 403；AI 非白名单接口 USER 403）、`verify-deployment.js` 38 PASS、`verify-phase4.js` 16 PASS、`verify-minio.js` 13 PASS（均 0 FAIL）；`medical-ai` 六模块单测 130 项运行 / 0 失败（4 跳过）+ 网关单测 8 项通过；`Docker健康检查.bat` 实测 13/13 healthy、`/api/v1/system/health` UP、9 个入口 HTTP 状态正常；`verify-es.js` 32 PASS / 0 FAIL（IK 医疗词典 `司美格鲁肽/2型糖尿病` 成词、样例 2 条 + 真实库导入后 ES 计数与 PG 一致、关键词 `hypertension`/`限盐` 与 kNN 均命中、`es-init` 9/9、Kibana 8.17.0 available + Data View `medical_chunk_read`、样例清理后索引只含 227 条合规切片）；`verify-es-rag.js` 32 PASS / 0 FAIL（`RAG_RETRIEVER=es` 双路召回、数字/sample 假副本被 PG 回查丢弃、发布+回填后 ES 自动写入与下线删除、补偿恢复并清多余副本且二次幂等、P50=23ms、停 ES 自动回退 pgvector 重启恢复、`/ai/chat` refs=3）；**数据采集（2026-12-25 新增）**：`verify-collector.js` 29 PASS / 0 FAIL（22 条内置语料入库 88 切片并自动发布、88/88 向量化、ES 227=PG、3 题检索 Top1 命中采集文档且 `retriever=es`、`/ai/chat` 引用痛风条目、投稿箱新增→采集→标签→切片→ES 命中→下线删除全链路通过），采集器上轮修复"未知数据源请求污染 lastResult"后复跑全绿。
> 因 Docker Hub 直连超时，所有基础镜像与 Dockerfile 的 `FROM` 统一使用华为云 DDN 镜像代理 `swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/`，pip 走阿里云源；首次构建完成后镜像已缓存，后续双击 `Docker启动.bat` 秒级启动。
