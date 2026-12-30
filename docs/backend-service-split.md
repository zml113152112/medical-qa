# 后端三服务拆分设计（admin / mini / knowledge）

> **阅读提示（2026-12-25 更新）**：后端源码已重组为 `D:\git\medical-qa\medical-ai` 六模块工程（`common` / `entity` / `dubbo` / `admin` / `mini` / `knowledge`），实体与 DTO/VO 抽到 `medical-ai-entity`，mini→knowledge 内部召回由 HTTP `/internal/rag/retrieve` 改为 **Dubbo**（契约模块 `medical-ai-dubbo`）。本文中涉及 `medical-qa-backend` 路径、`InternalRagController`、`HttpKnowledgeRetrievalClient`、`KNOWLEDGE_SERVICE_URL` 等描述为上一阶段设计记录，最新实现以 `docs/medical-ai-modules-dubbo.md` 为准；服务划分、网关路由、表归属、鉴权等仍适用。
>
> 时间：2026-12-24（2026-12-25 三服务定型）　范围：`D:\git\medical-qa\medical-ai`（开发，Maven 六模块）→ `D:\medical-qa\medical-ai`（参考副本）
> 关联：`docs/microservice-nacos-gateway.md`（Nacos + Gateway 改造）、`docs/medical-ai-modules-dubbo.md`（六模块与 Dubbo）、`deploy/docker/README.md`（编排细节）、`README.md`

## 1. 目标与结论

把原来的单体后端 `medical-qa-server`（14 个 Controller / 19 个 Mapper 同一进程）按业务域拆成三个独立部署的 Spring Boot 微服务，实现"只提供管理后台 / 只提供小程序 / 只提供知识库"的边界隔离：

| 微服务（Nacos 服务名） | 端口 | 只提供 | 数据归属（只写自己的表） |
|---|---|---|---|
| `medical-qa-admin-service` | 8081 | 管理后台：登录/登出/当前用户、系统健康与信息、管理员初始化、管理端反馈审核列表 | `sys_user`、`sys_role`；只读 `qa_feedback`（审核列表） |
| `medical-qa-mini-service` | 8082 | 小程序/H5：AI 问答、会话历史、会话详情/删除、反馈提交与按消息查询、输入/输出安全审核、LLM 调用 | `qa_session`、`qa_message`、`qa_reference`、`qa_feedback`（写入） |
| `medical-qa-knowledge-service` | 8083 | 知识库（公开只读 + 管理端）：分类/标签/文档/版本/解析任务/切片/审核/发布/下线/回滚/向量化/Embedding/混合检索与 Rerank；内部召回接口 `/internal/rag/retrieve` | 知识库全部表（10 张）+ `sys_audit_log`；视图 `v_rag_eligible_chunks` |
| `medical-qa-gateway`（已有） | 8088 | 唯一外部入口：登录保护、角色权限、按路径路由到三个服务 | 无（只读 Redis 令牌） |

结论：现有写入基本是单表操作、没有跨表事务，拆分风险低；三个服务共用同一个 PostgreSQL 实例与 Redis（按域分表、各自写各自的表），通过 Nacos 注册发现 + Gateway 路径路由 + 内部 HTTP 召回打通。

## 2. 架构图

```
                         管理后台 admin-web (5173)       小程序 H5 (5174)
                                  \                        /
                                   \   /api (Nginx)       /
                                    v                   v
                           ┌───────────────────────────────┐
                           │  Spring Cloud Gateway  (8088) │
                           │  AuthGlobalFilter：Bearer→Redis 令牌
                           │  401 / 403 拦截 + 路径路由      │
                           └───┬───────────┬───────────┬───┘
         /api/v1/auth/**       │           │           │  /api/v1/knowledge/**
         /api/v1/system/**     │           │           │  (含 public 只读)
         /api/v1/ai/feedback/list          │           │
         /swagger-ui/** 等     v           │           v
                 ┌──────────────────┐      │     ┌─────────────────────────┐
                 │ admin-service    │      │     │ knowledge-service       │
                 │ 8081             │      │     │ 8083                    │
                 │ 登录/令牌写入 Redis │      │     │ 文档/切片/审核/向量化    │
                 │ 系统健康/信息      │      │     │ Embedding/混合检索/Rerank│
                 │ 反馈审核(只读)     │      │     │ /internal/rag/retrieve  │
                 └──────────────────┘      │     └────────────▲────────────┘
                                           │                  │ 内部 HTTP 召回
                                           v                  │ （容器内网，不经网关）
                                  ┌──────────────────┐        │
                                  │ mini-service 8082│────────┘
                                  │ 问答/会话/反馈提交 │
                                  │ Prompt/LLM/审核   │
                                  └──────────────────┘
                 共享：Redis(登录令牌) · PostgreSQL(按域分表) · Nacos(注册+配置)
```

## 3. 工程结构（Maven 多模块）

```
D:\git\medical-qa\medical-qa-backend\
├── pom.xml                         父工程（Spring Boot 3.5.6 / Spring Cloud 2025.0.0 / SCA 2025.0.0.0）
├── medical-qa-common\              公共库（jar，~23 类）
│   └── com.medical.{common,utils,security,config}
├── medical-qa-knowledge-service\   知识库服务（97 个源文件，可执行 boot jar）
├── medical-qa-admin-service\       管理后台服务（17 个源文件）
└── medical-qa-mini-service\        小程序服务（32 个源文件）
```

- 包名保持 `com.medical.**` 不变，三个启动类均在 `com.medical` 根包，自动扫描自身模块与 common 中的 Bean（`@ConfigurationPropertiesScan` + `@MapperScan("com.medical.mapper")`）。
- 旧单体仓库 `medical-qa-server` 与原生便携模式已移除；现网仅运行三个微服务（旧单体 jar 已删除）。

### 3.1 `medical-qa-common` 内容

| 类别 | 类 |
|---|---|
| 统一响应/异常 | `Result`、`ResultCode`、`BusinessException`、`GlobalExceptionHandler`、`PageResult`、`JsonbStringTypeHandler`、`VectorStringTypeHandler` |
| 配置属性 | `KnowledgeProperties`、`QaProperties`、`SecurityProperties`（纯 POJO，各服务按需读取自己的字段） |
| 公共配置 | `MybatisPlusConfig`、`OpenApiConfig`、`WebMvcConfig`（注册拦截器 + CORS） |
| 鉴权与安全 | `AuthContext`、`LoginUser`、`RequireRole`、`AuthInterceptor`、`TokenResolver`（SPI）、`RedisTokenResolver`（只读 Redis）、`MedicalSafetyGuard`、`SafetyCheckResult` |
| 工具 | `KeywordMatcher`、`SensitiveInfoMasker`、`TimeUtil` |
| 共享模型 | `com.medical.ai.KnowledgeCandidate`（检索片段，knowledge 返回 / mini 反序列化） |

**鉴权改造要点**：`AuthInterceptor` 原来直接依赖 `AuthService`，拆分后改为依赖 `TokenResolver` 接口；`admin-service` 的 `AuthService implements TokenResolver`（Redis 为准 + 内存兜底，负责登录/登出）；`knowledge-service`、`mini-service` 各提供一个 `TokenResolverConfig`，返回 `RedisTokenResolver`（只读 `medical:auth:token:<token>`，不写令牌）。

## 4. 接口归属对照（原 38 个端点）

| 原 Controller | 拆分后所在服务 | 路径 | 说明 |
|---|---|---|---|
| `AuthController` | admin | `/api/v1/auth/login`、`/logout`、`/current` | 登录写 Redis 共享令牌 |
| `SystemController` | admin | `/api/v1/system/health`、`/info` | 不再依赖 `ModelProvider` Bean，`provider` 读配置 `medical.ai.provider`；`stage=phase-5-microservice` |
| `AdminQaFeedbackController`（新） | admin | `GET /api/v1/ai/feedback/list` | 原 `QaFeedbackController#recent`，`@RequireRole("ADMIN")` |
| `AiChatController` | mini | `/api/v1/ai/chat`、`/history`、`/session/{id}` GET/DELETE | `QaServiceImpl`/`QaSessionStore` |
| `QaFeedbackController` | mini | `POST /api/v1/ai/feedback`、`GET /api/v1/ai/feedback?messageId=` | 去掉 `/list` |
| `CategoryController`、`TagController`、`DocumentController`、`ChunkController`、`ParseTaskController`、`ReviewController`、`VectorizationController`、`RagDebugController`、`DashboardController`、`PublicController` | knowledge | `/api/v1/knowledge/**`（含 `/public/**`） | 管理端 + C 端公开只读统一由知识库服务提供，网关按前缀整段路由 |
| `InternalRagController`（新） | knowledge | `POST /internal/rag/retrieve` | 内部召回：`{question, topK}` → `Result<List<KnowledgeCandidate>>` |

### 4.1 内部召回契约

```http
POST http://medical-qa-knowledge-service:8083/internal/rag/retrieve
Content-Type: application/json

{ "question": "什么是高血压？", "topK": 3 }
```

```json
{ "code": 200, "message": "success", "data": [
  { "chunkId": "...", "documentId": "...", "title": "...", "content": "...",
    "source": "...", "publisher": "...", "version": "v1.0", "sourcePage": "第 1 章", "score": 0.83 }
] }
```

- 实现：`RagRetrievalService.retrieve(question, topK)` = `KnowledgeRetriever.retrieve`（pgvector/mock 混合召回 6 条）+ `RerankProvider.rerank`（hybrid/mock 重排）+ 取前 `topK`（默认 3，上限 10）。
- 幂等、无副作用；`/internal/**` 不在网关路由内，仅 Docker 内网可达（三个服务都不映射宿主机端口）。
- mini 侧 `HttpKnowledgeRetrievalClient`（连接/读取超时 3s/10s）：knowledge 不可用时记录 WARN 并返回空上下文，问答自动降级为「资料不足」，不会抛 500 或伪造引用。

## 5. 网关路由与鉴权

### 5.1 路由（`nacos-config/medical-qa-gateway.yaml`）

| order | id | 路径断言 | 目标 |
|---|---|---|---|
| -1 | `medical-qa-admin-feedback` | `/api/v1/ai/feedback/list` | `lb://medical-qa-admin-service` |
| 0 | `medical-qa-admin-service` | `/api/v1/auth/**`、`/api/v1/system/**`、`/swagger-ui/**`、`/swagger-ui.html`、`/v3/api-docs/**`、`/webjars/**` | `lb://medical-qa-admin-service` |
| 10 | `medical-qa-mini-service` | `/api/v1/ai/**` | `lb://medical-qa-mini-service` |
| 20 | `medical-qa-knowledge-service` | `/api/v1/knowledge/**` | `lb://medical-qa-knowledge-service` |

> `feedback/list` 用 `order: -1` 先于 `/api/v1/ai/**` 匹配，避免被小程序路由抢走。

### 5.2 鉴权

- 网关 `gateway.auth.permit-paths` + `permit-rules` + `rules`（**2026-12-25 白名单已收紧为最小放行**）：`permit-paths` 仅登录 `/auth/login` 与健康检查 `/system/health`；`permit-rules` 按方法放行小程序 C 端 `POST /ai/chat`、`GET /ai/history`、`GET|DELETE /ai/session/**`、`POST|GET /ai/feedback` 与知识库公开只读 `GET /knowledge/public/**`；`/knowledge/**`（非 public）GET 需 ADMIN/REVIEWER、写需 ADMIN；`/ai/feedback/list`、`/system/info`、Swagger 文档、AI 非白名单接口兜底仅 ADMIN；actuator 不再列入白名单。
- 三个服务共享同一 Redis 令牌键 `medical:auth:token:<token>`（JSON：`id/username/nickname/roleCode/roleName/token/expireAt`）。
- 纵深防御：`AuthInterceptor`（common）在每个服务仍按路径校验 Bearer + `@RequireRole`；`TokenResolver` 由各服务按角色提供（admin 可写，mini/knowledge 只读）。

## 6. 数据表归属（共库分表）

| 服务 | 拥有的表（可写） | 只读/说明 |
|---|---|---|
| admin | `sys_user`、`sys_role` | 只读 `qa_feedback`（反馈审核列表，由 mini 写入） |
| mini | `qa_session`、`qa_message`、`qa_reference`、`qa_feedback` | — |
| knowledge | `medical_category`、`medical_tag`、`medical_document`、`medical_document_file`、`medical_document_version`、`medical_document_tag`、`medical_document_parse_task`、`medical_document_review`、`medical_chunk`、`sys_audit_log` | 视图 `v_rag_eligible_chunks`；不写 `qa_*` |

- 三个服务连接同一个 `medical_qa` 库（`spring.datasource` 指向同一 PostgreSQL），按上表划分写入边界；跨域读取只有"admin 读 `qa_feedback`"一项。
- `VectorizationScheduler` 与 `medical.rag.vectorization.on-startup` 仅在 knowledge-service 存在，避免多实例重复触发回填。

## 7. Nacos 配置（4 份 dataId，由 `nacos-init` 自动发布）

| dataId | 内容要点 |
|---|---|
| `medical-qa-knowledge-service.yaml` | 端口 8083、数据源、Redis、`medical.ai.embedding.*`、`medical.rag.*`（含 vectorization）、`medical.knowledge.upload/minio/chunk/parse/review`、日志 |
| `medical-qa-mini-service.yaml` | 端口 8082、数据源、Redis、`medical.ai.provider/openai.*`、`medical.qa.*`（session-store/history-turns）、`medical.knowledge.client/service-url`、`medical.security.*` 关键词 |
| `medical-qa-admin-service.yaml` | 端口 8081、数据源、Redis、`medical.ai.provider`（仅展示）、`medical.knowledge.auth.token-ttl-seconds/default-admin-password` |
| `medical-qa-gateway.yaml` | 4 条路由、HttpClient 超时、Redis、CORS、`gateway.auth.*`（白名单 + 角色规则） |

- 各服务 `application.yml` 末尾用 `---` + `spring.config.activate.on-profile: "!test"` 导入 `optional:nacos:<service>.yaml?serverAddr=...&group=...&refreshEnabled=true`；`test` profile 不导入（单测离线）。
- `nacos-init` 踩坑：向 Nacos 3.0.3 发布（`POST /nacos/v1/cs/configs`）后**立即回读可能读到旧值/空值**（写入持久化有延迟），`init-nacos-config.js` 已改为最多重试 12 次 × 1 秒再比对，实机 4/4 `[PASS]`。
- 旧的单服务配置 `medical-qa-service.yaml` 及其归档（`docs/archive/medical-qa-service.legacy.yaml`）已删除；当前发布 4 份 Nacos 配置。

## 8. Docker 编排变更

| 变更 | 内容 |
|---|---|
| 新增通用镜像 | `deploy/docker/Dockerfile.service`（`ARG JAR_FILE` / `ARG SERVICE_PORT`，健康检查用 `${SERVICE_PORT}` 探测 `/actuator/health`） |
| 替换 `backend` | 由单个 `medical-qa-backend` 替换为 `medical-qa-knowledge-service`(8083)、`medical-qa-mini-service`(8082)、`medical-qa-admin-service`(8081)，全部仅 `expose` 不映射宿主机 |
| 依赖链 | nacos → nacos-init → knowledge → mini；admin 依赖 nacos/nacos-init/postgres/redis；gateway 依赖三个服务 healthy 后启动 |
| 环境变量 | `SERVICE_JAVA_OPTS=-Xms192m -Xmx384m`（三服务各自 JVM）；其余按域下发（Embedding/MinIO 只在 knowledge，AI/QA/安全关键词只在 mini）；mini 经 Dubbo（Nacos 注册，knowledge 20883）召回，无内部 HTTP 地址 |
| jar 产物 | `app/medical-ai-knowledge-service-1.0.0.jar`、`app/medical-ai-mini-service-1.0.0.jar`、`app/medical-ai-admin-service-1.0.0.jar`（旧 `medical-qa-*-service-1.0.0.jar` 与 `medical-qa-server-1.0.0.jar` 已移除） |
| 脚本 | `verify-gateway-auth.js`（含白名单收紧断言）；`verify-deployment.js` 部署文件清单与 Docker 13 容器断言；`Docker健康检查.bat` 逐容器 13 项；`Docker启动/状态.bat` 文案；`config/deploy.json` 增 `services` 与 4 个 dataId |

## 9. 排障速查

| 现象 | 处理 |
|---|---|
| 网关 `/api/v1/ai/chat` 返回 `code=500` | mini 启动失败或未健康：`docker compose logs medical-qa-mini-service`；确认 `depends_on` 中 knowledge healthy |
| 问答正常但 `references` 为空 | knowledge 不可达或 Dubbo 降级：`docker compose logs medical-qa-mini-service` 查 Dubbo 召回日志、`docker compose logs medical-qa-knowledge-service` 查 provider 注册；确认两容器健康且在同一 Docker 网络 |
| 管理后台登录 401/无法登录 | `docker compose logs medical-qa-admin-service`；确认 `sys_user` 已有账号（`AdminInitializer` 仅在 `sys_user` 为空时以配置密码创建 admin） |
| 请求 404 但服务正常 | 检查 Nacos `medical-qa-gateway.yaml` 路由是否已更新为 4 条（旧配置只有 `lb://medical-qa-service`，目标服务已不存在） |
| `nacos-init` 退出码 1 | 查看 `docker compose logs nacos-init`；若为回读内容不一致，确认脚本已含回读重试（12×1s），或直接 `docker compose run --rm nacos-init` 重跑 |
| 内存偏紧 | 三个服务默认各 `-Xms192m -Xmx384m`（合计上限 ~1.15 GB），在 `.env` 调小 `SERVICE_JAVA_OPTS` |
| 修改代码后重建 | 在 `D:\git\medical-qa\medical-ai` 执行 `mvn -pl <module> -am package -DskipTests`（`JAVA_HOME=D:\medical-qa\bin\jdk-21`、Maven 用 `D:\medical-qa\bin\maven-3.9.9`），把对应 `target/*.jar` 复制到 `D:\medical-qa\app\`，再 `docker compose up -d --build --force-recreate <service>` |
