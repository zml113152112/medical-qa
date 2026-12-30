# 微服务、Nacos 与 Gateway 网关鉴权设计

> 本文档由第五阶段（2026-12-24“单体后端 + Nacos + Gateway”）设计文档精简更新而来；旧单体后端（8080）与原生便携模式已移除，过时的双服务架构、模式对比、历史验收与文件变更清单已删除。
> 现网架构：`medical-ai` 三微服务（admin 8081 / mini 8082 / knowledge 8083 + Dubbo 20883）+ Spring Cloud Gateway 8088 + Nacos 3.0.3 + PostgreSQL/Redis/MinIO/Embedding + Elasticsearch 8.17/Kibana（13 个常驻容器 + 2 个初始化任务），4 份 Nacos 配置（`knowledge/mini/admin-service.yaml`、`gateway.yaml`）。完整架构与验收以根 `README.md`、`docs/backend-service-split.md`、`docs/medical-ai-modules-dubbo.md`、`deploy/docker/README.md` 为准。

---

## 1. 当前实现概览

| 能力 | 实现 |
|---|---|
| 服务拆分 | `medical-ai` 六模块 → `medical-qa-admin-service`(8081) / `medical-qa-mini-service`(8082) / `medical-qa-knowledge-service`(8083 + Dubbo 20883)；mini→knowledge 召回经 Dubbo `KnowledgeRetrievalDubboService` |
| Nacos | `medical-qa-nacos`（3.0.3 standalone + Derby 卷）；`nacos-init` 发布 4 份配置（`knowledge/mini/admin-service.yaml`、`gateway.yaml`），应用 `spring.config.import` 导入、本地 yml 兜底 |
| Gateway 登录保护 | 全局过滤器 `AuthGlobalFilter` 校验 `Authorization: Bearer <token>`，令牌取 Redis `medical:auth:token:<token>`（admin 写，网关与 mini/knowledge 读） |
| 角色权限 | Nacos 下发 `gateway.auth.rules`（路径 + 方法 → 允许角色）网关返回 403；后端 `@RequireRole` 保留作纵深防御 |
| 限流 | `RateLimitGlobalFilter`（order = -200）按「客户端 IP + 路由分组」做 Redis 令牌桶限流，规则由 Nacos `gateway.rate-limit.rules` 下发，超限返回 HTTP 429 统一 JSON |
| 熔断降级 | 4 条路由均挂 `CircuitBreaker` 过滤器（Resilience4j），失败率/慢调用率超阈值或调用超时后 `forward:/fallback/<服务>` 返回 HTTP 503 统一 JSON |
| 当前验收 | 以根 `README.md` 第 6 节为准（`verify-gateway-auth.js`、`verify-deployment.js` 等；未配 DeepSeek API Key 时 `/ai/chat` 引用相关项预期失败） |

---

## 2. 架构

```text
 浏览器 / 管理后台 5173 ──┐
 小程序 H5 5174 ──────────┼──►  Spring Cloud Gateway  8088   ← 唯一对外入口
 外部 API 调用 ───────────┘        │
                                   │ ① CORS（CorsWebFilter）
                                   │ ② 白名单 permit-paths / permit-rules（按方法最小放行）
                                   │ ③ Bearer 令牌存在性 + 有效性（Redis: medical:auth:token:<token>）
                                   │ ④ 角色权限规则（Nacos: gateway.auth.rules）→ 越权 403
                                   │ ⑤ 写入 X-Auth-User / X-Auth-Role（覆盖客户端伪造值）
                                   ▼
       ┌───────────────────────┬──────────────────────────┬───────────────────────────┐
 lb://medical-qa-admin-service  lb://medical-qa-mini-service  lb://medical-qa-knowledge-service
   (8081，仅容器内网)              (8082，仅容器内网)              (8083，仅容器内网；Dubbo 20883)
                                                               │ ▲ mini → Dubbo 召回 → knowledge
   PostgreSQL(+pgvector) / Redis / MinIO / Embedding(8090) / Nacos / Elasticsearch(9200 检索副本)
```

- **对外仅暴露网关 8088**：三个后端服务仅在容器内 `expose`（8081/8082/8083），不映射宿主机；服务间召回走 Dubbo。
- **管理后台与 H5**：`nginx/admin.conf`、`nginx/h5.conf` 的 `/api/` 反代到 `http://gateway:8088`。
- **数据与检索**：PostgreSQL 为唯一真源；ES 8.17 承担 RAG 双路召回（BM25 + kNN），故障自动回退 pgvector。

---

## 3. 版本与依赖

| 组件 | 版本 | 说明 |
|---|---|---|
| Java / Spring Boot | 21 / 3.5.6 | 后端与网关一致 |
| Spring Cloud | 2025.0.0 | 与 Boot 3.5.x 对应 |
| Spring Cloud Alibaba | 2025.0.0.0 | 内置 nacos-client 3.0.3 |
| Spring Cloud Gateway | 4.3.0 | starter：`spring-cloud-starter-gateway-server-webflux`（SC 2025 新坐标），配置前缀 `spring.cloud.gateway.server.webflux.*` |
| Nacos Server | 3.0.3 | 镜像 `swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/nacos/nacos-server:v3.0.3` |

后端 `pom.xml` 新增：`spring-cloud-dependencies` / `spring-cloud-alibaba-dependencies` 两个 BOM，以及 `spring-cloud-starter-alibaba-nacos-discovery`、`spring-cloud-starter-alibaba-nacos-config`。
网关模块 `D:\git\medical-qa\medical-qa-gateway` 依赖网关 starter、Nacos discovery/config、`spring-cloud-starter-loadbalancer`、`spring-boot-starter-data-redis-reactive`、actuator。

---

## 4. 容器与服务清单（13 个常驻 + 2 个一次性任务）

| 服务 | 容器名 | 端口 | 说明 |
|---|---|---|---|
| `nacos` | `medical-qa-nacos` | 8848 API / 9848 gRPC / 8849 控制台 | 注册中心 + 配置中心，`MODE=standalone`，卷 `nacos-data`、`nacos-logs` |
| `nacos-init` | `medical-qa-nacos-init` | — | 一次性任务（`Exited (0)`）：等 Nacos 健康后执行 `scripts/init-nacos-config.js` 发布 4 份配置并回读校验 |
| `gateway` | `medical-qa-gateway` | **8088**（宿主） | Spring Cloud Gateway，登录保护 + 角色权限 |
| `medical-qa-admin-service` | 同名 | 8081（仅容器内） | 登录/登出/当前用户、系统健康与信息、管理端反馈列表、Token 统计 |
| `medical-qa-mini-service` | 同名 | 8082（仅容器内） | 小程序 AI 问答、会话历史、反馈、安全审核、LLM 调用 |
| `medical-qa-knowledge-service` | 同名 | 8083（仅容器内）+ Dubbo 20883 | 知识库管理、切片/向量化/RAG 召回、采集 |
| `postgres` | `medical-qa-postgres` | 5432 | PostgreSQL 16 + pgvector |
| `redis` | `medical-qa-redis` | 6379 | 缓存 + 共享登录令牌 |
| `minio` | `medical-qa-minio` | 9000 / 9001 | 文档对象存储（`minio-data`） |
| `embedding` | `medical-qa-embedding` | 8090 | BGE 中文 512 维语义服务 |
| `admin-web` | `medical-qa-admin-web` | 5173 | Nginx 托管 `app/admin`，`/api` → `gateway:8088` |
| `h5-web` | `medical-qa-h5-web` | 5174 | Nginx 托管 `app/h5`，`/api` → `gateway:8088` |
| `elasticsearch` | `medical-qa-es` | 9200 | ES 8.17 + IK + 医疗词典（RAG 召回副本） |
| `kibana` | `medical-qa-kibana` | 5601 | Kibana 8.17（中文，Discover 视图 `medical_chunk_read`） |
| `es-init` | 一次性 | — | 建 pipeline / 模板 / 索引 / 读写别名 / Kibana Data View |

依赖拓扑：`nacos → nacos-init → knowledge / admin → mini → gateway → admin-web / h5-web`；`postgres / redis / minio / embedding` 为前置健康依赖；`elasticsearch → kibana → es-init` 为异步检索支线，不阻塞业务。完整定义见 `deploy/docker/docker-compose.yml`。

---

## 5. Nacos 配置中心

### 5.1 部署要点

- `MODE=standalone` + 内置 Derby（`nacos-data` 卷），JVM `-Xms256m -Xmx512m`。
- 端口：容器内 **8848** 为 HTTP API/OpenAPI，**9848** 为客户端 gRPC；**8080 为 Console**，宿主机映射为 **8849**。
- **Nacos 3.x 必填变量**：即使 `NACOS_AUTH_ENABLE=false`，启动脚本仍强制校验 `NACOS_AUTH_TOKEN`（Base64 且解码 ≥32 字节）、`NACOS_AUTH_IDENTITY_KEY`、`NACOS_AUTH_IDENTITY_VALUE`，缺省会以 `env NACOS_AUTH_TOKEN must be set with Base64 String.` 退出（退出码 255）。已在 compose 与 `.env` 中提供默认值。
- 鉴权：本地默认 `NACOS_AUTH_ENABLE=false`（仅本机 + Docker 内网可访问 8848/8849）；生产开启时改为 `true`、替换 `NACOS_AUTH_TOKEN` 为自有密钥，并在 各服务与 gateway 注入 `NACOS_USERNAME` / `NACOS_PASSWORD`。
- 健康检查：`curl -fsS http://127.0.0.1:8849/v3/console/health/readiness || curl -fsS http://127.0.0.1:8848/nacos/v3/admin/core/state`（容器的 Console 端口为 8080，映射到宿主 8849）
  （Nacos 3.0 已下线 v1/v2 的 `console/health/*` 端点，返回 410/404，不能沿用旧写法。）

### 5.2 托管的配置文件

源文件位于 `D:\medical-qa\nacos-config\`（版本化、可读、可评审），由 `nacos-init` 发布 4 份：

| 文件（= dataId） | group | 内容 |
|---|---|---|
| `medical-qa-admin-service.yaml` | `DEFAULT_GROUP` | 管理后台服务：数据源 / Redis / 令牌 TTL / 管理员初始化 / 日志 |
| `medical-qa-mini-service.yaml` | `DEFAULT_GROUP` | 小程序服务：数据源 / Redis / 大模型（DeepSeek，`api-key`） / QA / 安全关键词 / 日志 |
| `medical-qa-knowledge-service.yaml` | `DEFAULT_GROUP` | 知识库服务：数据源 / Redis / Embedding / RAG / ES / 采集 / 上传与 MinIO / 向量化 / 日志 |
| `medical-qa-gateway.yaml` | `DEFAULT_GROUP` | 网关：4 条路由（admin order 0、admin-feedback order -1、mini order 10、knowledge order 20）、Redis、CORS、`gateway.auth`（白名单 + 角色规则） |

**加载优先级**：`Nacos 配置 > 应用内 application.yml`。各服务 `application.yml` 只保留引导项（应用名、Nacos 地址、本地兜底默认值），并通过 `!test` profile 的 `spring.config.import: optional:nacos:medical-qa-<xxx>-service.yaml?...` 导入 Nacos 配置；`test` profile 不导入 Nacos，保证单测离线可重复。

**生效验证**：容器日志出现 `[Nacos Config] Load config[dataId=medical-qa-*-service.yaml, group=DEFAULT_GROUP] success`，`/actuator/info` 返回 `app.name` / `version` / `stage` 来自 Nacos 配置。

### 5.3 自动发布脚本 `scripts/init-nacos-config.js`

- 轮询 `/nacos/v3/admin/core/state` 等待 Nacos 就绪（最长 180 s）；
- 对 `nacos-config/*.yaml` 逐个发布：**优先 `POST /nacos/v1/cs/configs`**（Nacos 3.0.3 关闭鉴权时唯一可用的写接口；`v3/admin` 返回 403「User not found」、`v2` 返回 410 Gone）；
- 发布后用 `GET /nacos/v3/client/cs/config` 回读并逐字符比对（兼容换行符差异）；
- 幂等：重复执行即覆盖更新；
- 手工执行：`cd /d D:\medical-qa && node scripts\init-nacos-config.js`。

### 5.4 动态修改配置

1. 浏览器打开 Nacos 控制台 `http://localhost:8849`（默认无需登录）→ 配置管理 → 配置列表 → `DEFAULT_GROUP`；
2. 编辑 `medical-qa-gateway.yaml`（例如调整白名单、角色规则、路由）或 `medical-qa-mini-service.yaml`（例如切换大模型 `medical.ai.provider` / `api-key`），点「发布」；
3. 网关 `@ConfigurationProperties`（`AuthProperties`、`CorsProperties`）与网关路由、后端 `@ConfigurationProperties` 随 Nacos 配置刷新事件自动重新绑定，**无需重启**；
4. 若重建了 `nacos-data` 卷导致配置丢失，重新执行 `docker compose up -d nacos-init`（或手工运行脚本）即可从 `nacos-config/` 恢复。

---

## 6. 网关鉴权设计（`medical-qa-gateway`）

### 6.1 过滤器流程（`AuthGlobalFilter`，order = -100）

1. `gateway.auth.enabled=false` 时直接放行（仅用于本地排障）；
2. `OPTIONS` 预检放行（CORS 由 `CorsWebFilter` 统一处理）；
3. 命中 `permit-paths` 白名单 → 放行；
4. 读取 `Authorization`：缺失 / 非 `Bearer ` 前缀 → 返回 `{"code":401,"message":"未登录或登录已过期"}`；
5. 以 `medical:auth:token:<token>` 从 Redis 读取共享令牌（响应式 `ReactiveStringRedisTemplate`，3 s 超时）：
   - key 不存在、JSON 解析失败、`expireAt`（毫秒时间戳）已过期 → 401；
   - Redis 异常/超时 → **fail-closed**，返回 `{"code":500,"message":"认证服务暂不可用，请稍后重试"}`；
6. 按 `gateway.auth.rules` 顺序匹配首个「路径 + 方法」命中的规则，检查令牌 `roleCode` 是否在 `roles` 中；不满足 → `{"code":403,"message":"无权限访问"}`；
7. 通过后移除客户端传入的 `X-Auth-User` / `X-Auth-Role`，写入网关解析出的真实值，再转发下游。

**响应约定**：HTTP 状态码统一 200，业务码在 body（`code=401/403/500`），与后端 `Result` 一致——管理后台 `request.js` 依据 `body.code===401` 清理 token 并跳登录，验收脚本同样断言 `body.code`。

### 6.2 共享登录令牌（后端 ↔ 网关）

- **写入方（后端 `AuthService`）**：登录成功时写 Redis `medical:auth:token:<token>`，TTL = `medical.knowledge.auth.token-ttl-seconds`（7200 s），值为 JSON：
  ```json
  {"id":"2136085759225147393","username":"admin","nickname":"系统管理员",
   "roleCode":"ADMIN","roleName":"系统管理员","token":"<token>","expireAt":1798131928000}
  ```
- **清理方（后端）**：登出时删除 Redis key；`resolve()` 发现过期会主动删除。
- **读取方（网关）**：只读校验（`roleCode`、`expireAt`），不写。
- **后端兜底**：Redis 不可用时 `AuthService` 回退内存 Map（10 s 熔断窗口），保证单测（Redis 自动配置被排除）可用；Docker 模式下 Redis 正常时始终以 Redis 为准，因此「网关放行 ⇒ 后端认可」「登出 ⇒ 网关立即拒绝」完全一致。

### 6.3 白名单（`gateway.auth.permit-paths` + `gateway.auth.permit-rules`，2026-12-25 收紧为最小放行）

> 早期白名单较宽（含 `/api/v1/system/**`、`/actuator/**`、Swagger、actuator 等）。2026-12-25 起网关新增**方法级白名单** `permit-rules`（路径 + HTTP 方法同时命中才免登录），白名单只保留登录、健康检查、C 端小程序内容接口与知识库公开只读接口，防止模块接口清单与内容泄露；完整配置以 `nacos-config/medical-qa-gateway.yaml` 为准（Nacos 发布后自动刷新，无需重启网关）。

| 类型 | 路径 | 方法 | 原因 |
|---|---|---|---|
| `permit-paths` | `/api/v1/auth/login` | 不限 | 登录接口本身 |
| `permit-paths` | `/api/v1/system/health` | 不限 | 健康检查（容器/编排/小程序首页探活）；`/api/v1/system/info` 已收紧为 ADMIN |
| `permit-rules` | `/api/v1/ai/chat` | POST | 小程序/H5 AI 问答 |
| `permit-rules` | `/api/v1/ai/history` | GET | 小程序/H5 会话历史 |
| `permit-rules` | `/api/v1/ai/session/**` | GET、DELETE | 小程序/H5 会话详情与删除 |
| `permit-rules` | `/api/v1/ai/feedback` | POST、GET | 用户反馈提交与按 messageId 查询回执 |
| `permit-rules` | `/api/v1/knowledge/public/**` | GET | 知识库 C 端公开只读（分类树、文档详情、关键词搜索） |

> **移除项**：`/api/v1/system/**` 收敛为仅 `/api/v1/system/health`；`/swagger-ui/**`、`/swagger-ui.html`、`/v3/api-docs/**`、`/webjars/**` 改为仅 ADMIN；`/actuator/**` 不再列入白名单（网关经 `management.endpoints.web.exposure.include=health` + `show-details: never` 只暴露自身 `/actuator/health`，返回 `{"status":"UP"}`）。

### 6.4 角色权限规则（`gateway.auth.rules`，顺序匹配，首个命中生效）

| 顺序 | 路径模式 | 方法 | 允许角色 | 对应后端注解 |
|---|---|---|---|---|
| 1 | `/api/v1/ai/feedback/list` | GET | ADMIN | `QaFeedbackController#recent @RequireRole("ADMIN")` |
| 2 | `/api/v1/knowledge/document/*/review` | POST | ADMIN、REVIEWER | `DocumentController#review @RequireRole({"ADMIN","REVIEWER"})` |
| 3 | `/api/v1/knowledge/parse/task/*/retry` | POST | ADMIN | `ParseTaskController#retry @RequireRole("ADMIN")` |
| 4 | `/api/v1/knowledge/**` | GET | ADMIN、REVIEWER | 各 Controller 类级 `@RequireRole({"ADMIN","REVIEWER"})` |
| 5 | `/api/v1/knowledge/**` | POST、PUT、DELETE | ADMIN | 上传/修改/删除/发布/下线/换文件/回滚/打标签/重建切片/分类与标签写操作/向量化回填与重建 |
| 6 | `/api/v1/system/**` | 不限 | ADMIN | 系统信息（版本/组件状态等）仅 ADMIN，`/system/health` 已在白名单 |
| 7 | `/swagger-ui/**`、`/swagger-ui.html`、`/v3/api-docs/**`、`/webjars/**` | 不限 | ADMIN | 接口文档仅 ADMIN，防接口清单/模型泄露 |
| 8 | `/api/v1/ai/**` | 不限 | ADMIN | AI 模块非白名单接口兜底仅 ADMIN |

- 未命中任何规则的受保护路径（如 `/api/v1/auth/current`、`/api/v1/auth/logout`）**只要求已登录**，任意角色可访问；
- 网关规则是「第一道闸门」，后端 `AuthInterceptor` + `@RequireRole` 完整保留，形成纵深防御（即使有请求绕过网关，后端仍会按注解校验）。

### 6.5 路由（`nacos-config/medical-qa-gateway.yaml`）

当前 4 条路由（按 `order` 升序匹配，避免 `/api/v1/ai/**` 抢占更具体的 `/api/v1/ai/feedback/list`）：

| order | 路由 id | 目标服务 | Path 断言 |
|---:|---|---|---|
| -1 | `medical-qa-admin-feedback` | `lb://medical-qa-admin-service` | `/api/v1/ai/feedback/list` |
| 0 | `medical-qa-admin-service` | `lb://medical-qa-admin-service` | `/api/v1/auth/**`、`/api/v1/system/**`、`/swagger-ui/**`、`/swagger-ui.html`、`/v3/api-docs/**`、`/webjars/**` |
| 10 | `medical-qa-mini-service` | `lb://medical-qa-mini-service` | `/api/v1/ai/**` |
| 20 | `medical-qa-knowledge-service` | `lb://medical-qa-knowledge-service` | `/api/v1/knowledge/**` |

`lb://` 由 `spring-cloud-starter-loadbalancer` + Nacos 服务发现解析到健康实例。
每条路由均挂载 `CircuitBreaker` 过滤器：`admin` 路由（含 `admin-feedback`）→ `adminCircuitBreaker` / `forward:/fallback/admin`，`mini` 路由 → `aiCircuitBreaker` / `forward:/fallback/ai`，`knowledge` 路由 → `knowledgeCircuitBreaker` / `forward:/fallback/knowledge`。

### 6.6 限流（`RateLimitGlobalFilter`，order = -200）

- 执行顺序早于 `AuthGlobalFilter`（-100），在进入 Redis 鉴权与后端前拦截突发流量；规则按顺序首个命中生效，未命中规则不限流。
- 令牌桶脚本在 Redis 原子执行（`DefaultRedisScript` + `ReactiveStringRedisTemplate`），key 为 `medical:ratelimit:v1:<规则id>:<客户端IP>:tokens|ts`，多实例共享配额；Redis 异常时 **fail-open** 放行并记录告警，避免限流组件拖垮主链路。
- 客户端 IP：当 TCP 远端为本机/内网地址（nginx 容器 172.x、回环）时取 nginx 注入的 `X-Real-IP` / `X-Forwarded-For` 最后一跳，否则用 TCP 远端地址，避免外网直连伪造代理头绕过。
- 响应：允许时带 `X-RateLimit-Remaining`；超限返回 **HTTP 429** 与 `{"code":429,"message":"请求过于频繁，请稍后重试","data":null}`，响应头 `Retry-After: 1`、`X-RateLimit-Remaining: 0`。

默认规则（`gateway.rate-limit.rules`，Nacos 可热更新，无需重启）：

| 规则 id | 路径模式 | 持续速率 replenish-rate | 突发 burst-capacity | 说明 |
|---|---|---:|---:|---|
| `admin` | `/api/v1/auth/**`、`/api/v1/system/**`、Swagger/OpenAPI 路径 | 30 次/秒 | 60 | 登录、系统信息、接口文档 |
| `ai` | `/api/v1/ai/**` | 10 次/秒 | 20 | AI 问答/会话/反馈（大模型调用成本高） |
| `knowledge` | `/api/v1/knowledge/**` | 80 次/秒 | 160 | 知识库公开检索 + 管理端知识库接口 |

> 调参：改 Nacos `medical-qa-gateway.yaml` 对应规则的 `replenish-rate` / `burst-capacity` 发布即可；压测时可临时调高限额，或设 `gateway.rate-limit.enabled: false` 关闭限流（Nacos 发布后热生效）。

### 6.7 熔断与降级（Resilience4j）

- 路由 `CircuitBreaker` 过滤器配置 `fallbackUri: forward:/fallback/<服务>`、`statusCodes: [500, 502, 503, 504]`；下游异常/超时/上述状态码计为失败，失败率或慢调用率达到阈值后熔断，期间直接由网关 `FallbackController` 返回 **HTTP 503** JSON：`{"code":503,"message":"<服务名>暂时不可用，请稍后重试","data":null}`。
- `resilience4j.circuitbreaker.instances` / `resilience4j.timelimiter.instances` 按服务分组（Nacos 与网关 `application.yml` 均有默认值）：

| 实例 | 窗口/最小调用 | 失败率阈值 | 慢调用阈值 | 熔断等待 | 半开放行 | 调用超时（TimeLimiter） |
|---|---|---:|---:|---:|---:|---:|
| `adminCircuitBreaker` | 20 / 10 | 50% | >5s | 10s | 3 | 15s |
| `knowledgeCircuitBreaker` | 20 / 10 | 50% | >10s | 15s | 3 | 60s |
| `aiCircuitBreaker` | 10 / 5 | 60% | >50s | 30s | 2 | 70s |

- 熔断等待结束后自动进入半开状态放行少量探测请求，全部/达标成功则恢复关闭；调用超时由 TimeLimiter 取消并触发降级，统一由网关处理，不影响其他路由。
- 降级 JSON 前端可直接展示：管理端 `request.ts`、小程序 `request.js` 均优先读取错误响应 `message`；HTTP 429/503 即使无 JSON 也有兜底中文提示。

## 7. 排障速查

| 现象 | 原因与处理 |
|---|---|
| `medical-qa-nacos` 反复 Restarting，日志 `env NACOS_AUTH_TOKEN must be set with Base64 String.` | Nacos 3.x 强制要求三项鉴权变量；检查 `.env` 中 `NACOS_AUTH_TOKEN`（Base64、解码 ≥32 字节）、`NACOS_AUTH_IDENTITY_KEY/VALUE` |
| nacos 一直 `health: starting` | 旧健康检查端点（v1/v2 console health）在 Nacos 3.0 已返回 410/404；compose 已改用 `/v3/console/health/readiness`（8080）+ `/nacos/v3/admin/core/state` 兜底 |
| 脚本发布配置报 403 / 410 | Nacos 3.0.3 关闭鉴权时 `v3/admin` 需管理员登录（403）、`v2` 已废弃（410）；脚本已改为优先 v1 `POST /nacos/v1/cs/configs`，回读用 `v3/client/cs/config` |
| 后端配置未生效（`/actuator/info` 还是旧值） | 确认 `nacos-init` 为 `Exited (0)`、对应服务日志出现 `[Nacos Config] Load config[dataId=medical-qa-*-service.yaml, group=DEFAULT_GROUP] success`；确认 `spring.config.import` 的 `!test` profile 文档存在且当前 profile 不是 `test` |
| 所有受保护接口 401 | ① 请求头是否为 `Authorization: Bearer <token>`；② Redis 是否存在 `medical:auth:token:<token>` 且未过期（`docker exec medical-qa-redis redis-cli TTL medical:auth:token:<token>`）；③ `gateway.auth.token-key-prefix` 与后端 `AuthService.TOKEN_KEY_PREFIX` 是否一致 |
| 返回 403 `无权限访问` | 当前角色不满足 Nacos `gateway.auth.rules` 中首个命中规则；在 Nacos 控制台调整规则顺序/角色后发布即生效 |
| 管理后台/H5 的 `/api` 报 502 | nginx 容器缓存旧上游配置；执行 `docker compose restart admin-web h5-web` |
| 网关 503 / 无可用实例 | 查看 Nacos 中 `medical-qa-admin-service` / `medical-qa-mini-service` / `medical-qa-knowledge-service` 实例是否 healthy；`docker compose logs gateway` 排查 |
| 接口返回 HTTP 429 `请求过于频繁，请稍后重试` | 命中 `gateway.rate-limit.rules`；看响应头 `Retry-After`，在 Nacos 调整对应规则 `replenish-rate` / `burst-capacity`，或确认是否 nginx 后端真实 IP 取值异常（检查 `X-Real-IP`） |
| 接口返回 HTTP 503 `<服务>暂时不可用，请稍后重试` | 下游不可用/超时触发熔断或降级；`docker compose ps` 看目标容器健康与日志，待恢复后半开探测通过自动关闭熔断 |
| 分布式限流计数在 Redis | `docker exec medical-qa-redis redis-cli KEYS 'medical:ratelimit:v1:*'` 查看各桶当前令牌与时间戳 |
| 开启 Nacos 鉴权 | `.env` 设 `NACOS_AUTH_ENABLE=true` 并替换 `NACOS_AUTH_TOKEN`；各服务与 gateway 注入 `NACOS_USERNAME` / `NACOS_PASSWORD`；`init-nacos-config.js` 已支持登录获取 `accessToken` |
