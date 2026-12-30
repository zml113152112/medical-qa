# 医疗健康知识问答系统 · 项目总览

> 定位：健康知识科普与医疗知识问答工具，不提供医疗诊断、处方、个体化治疗方案或替代医生的服务。
> 本文为当前架构与模块总览；**启动脚本、配置项、运维命令与验收结果以部署根目录 [`README.md`](../README.md) 为准**。旧阶段（单体 `medical-qa-server` / 原生便携模式）文档已清理。

## 一、系统组成（Docker 微服务模式）

| 组成 | 实现 | 入口 / 端口 |
|---|---|---|
| 管理后台 | Vue3 + TypeScript + Element Plus + Pinia（源码 `medical-qa-admin`，构建产物 `app/admin`） | `http://localhost:5173`（Nginx 容器 `medical-qa-admin-web`） |
| 小程序 | uni-app + Vue3（源码 `medical-qa-miniprogram`；微信产物 `dist/build/mp-weixin`，H5 产物 `app/h5`） | H5 `http://localhost:5174`（`medical-qa-h5-web`） |
| Spring Cloud Gateway | `medical-qa-gateway`：路由转发、登录保护、方法级白名单、角色规则、CORS | `http://localhost:8088`（API 唯一入口） |
| 管理后台服务 | `medical-qa-admin-service`（8081，仅容器内）：登录 / 登出 / 当前用户、系统健康与信息、管理端反馈列表、系统 Token 统计 | 经网关 `/api/v1/auth/**`、`/api/v1/system/**` |
| 小程序 / 问答服务 | `medical-qa-mini-service`（8082，仅容器内）：AI 问答、会话历史、反馈、输入/输出安全审核、DeepSeek 模型调用、Token 用量落库 | 经网关 `/api/v1/ai/**` |
| 知识库服务 | `medical-qa-knowledge-service`（8083，仅容器内 + Dubbo 20883）：文档/分类/标签/切片/审核/发布/解析任务、向量化、RAG 召回、采集、ES 同步 | 经网关 `/api/v1/knowledge/**` |
| 注册与配置中心 | Nacos 3.0.3（standalone + Derby），4 份配置：`medical-qa-{admin,mini,knowledge}-service.yaml`、`medical-qa-gateway.yaml` | API 8848 / gRPC 9848 / 控制台 `http://localhost:8849` |
| 数据库 / 缓存 / 存储 | PostgreSQL 16 + pgvector（5432，唯一真源）、Redis 7（6379，缓存 + 共享登录令牌）、MinIO（9000 API / 9001 控制台） | Docker 卷持久化 |
| 语义向量 | `medical-qa-embedding`（8090）：`BAAI/bge-small-zh-v1.5` ONNX，512 维，OpenAI 兼容 `/v1/embeddings` | `http://localhost:8090` |
| 检索副本 | Elasticsearch 8.17（9200，IK 分词 + 医疗词典，写别名 `medical_chunk_write` / 读别名 `medical_chunk_read`，BM25 + kNN 双路） | `http://localhost:9200`；Kibana 中文 Discover `http://localhost:5601` |
| 数据采集 | `medical.collector.*`：catalog 静态语料（6 个源，其中 `catalog-diseases-a` 默认停用）/ inbox 投稿箱 / http 外部源；幂等入库、审核发布、向量化并同步 ES；`COLLECTOR_SCHEDULED_AUTO_PUBLISH=true`（每小时整点定时自动发布），手动默认待审核 | `POST /api/v1/knowledge/collector/run`、`GET /status` |

## 二、目录结构（`D:\medical-qa`）

```text
D:\medical-qa\
├── Docker*.bat                # Docker 全栈安装 / 启动 / 停止 / 状态 / 健康检查
├── README.md                  # 部署运行手册（启动、配置、验收）
├── bin\                       # jdk-21、maven-3.9.9（源码构建用）
├── app\                       # 微服务 jar、embedding-service、models、app/admin、app/h5
├── data\                      # postgres / minio / knowledge / collector\inbox / logs / pids
├── deploy\docker\             # docker-compose.yml、.env、Dockerfile*、nginx、README.md
├── nacos-config\              # 4 份 Nacos 托管配置源
├── sql\                       # init.sql + migration\V1~V4
├── scripts\                   # 初始化、导入与验收脚本
├── reports\                   # 压测与召回评测报告
├── medical-ai\                # 后端源码参考副本（六模块 + medical-qa-gateway + embedding-service）
├── medical-qa-admin\          # 管理端 Vue3 + TS 源码
├── medical-qa-miniprogram\    # uni-app 小程序源码
└── docs\                      # 设计与说明文档
```

完整源码仓库位于 `D:\git\medical-qa`；`medical-ai\` 是同步后的只读参考副本（`target` 等已排除），改代码请在开发仓库编译，再将新 jar 复制到 `app\` 并重建容器。

## 三、快速启动与配置

1. 确认 Docker Desktop 已启动，双击 `D:\medical-qa\Docker启动.bat`（等价于在 `deploy\docker` 执行 `docker compose up -d --build`）；
2. 管理后台默认账号 `admin` / `CHANGE_ME_ADMIN_PASSWORD`（生产环境务必修改）；
3. 真实大模型为 DeepSeek：在 Nacos `medical-qa-mini-service.yaml` 配置 `medical.ai.openai.api-key`（`api-key: ${AI_API_KEY:}` 占位，填明文密钥时 `scripts/init-nacos-config.js` 会保留）；缺 Key 时 `/api/v1/ai/chat` 返回 `5001` 并提示配置位置；
4. 端口/开关/凭据集中在 `deploy\docker\.env`；服务配置以 Nacos（`nacos-config\*.yaml`）为准，`.env` 提供默认值；
5. 数据库迁移位于 `sql\migration\`（V1~V4），空卷首次启动自动执行；已有库命令行手工执行新增迁移。

## 四、接口分组（统一经网关 `http://localhost:8088`，返回 `{code, message, data}`）

| 分组 | 前缀 / 说明 |
|---|---|
| 认证与系统 | `/api/v1/auth/login`、`/logout`、`/current`；`/api/v1/system/health`（匿名）、`/info`（ADMIN）；Token 统计 `/api/v1/system/token/count`、`/usage`（ADMIN） |
| AI 问答 | `/api/v1/ai/chat`（白名单 POST）、`/ai/history`（白名单 GET）、`/ai/session/{id}`（白名单 GET/DELETE）、`/ai/feedback`（提交/查询）、`/ai/feedback/list`（ADMIN） |
| C 端公开知识 | `/api/v1/knowledge/public/categories`、`/search`、`/document/{id}`（白名单 GET，只返回审核通过 + 已发布 + 有效期内 + 启用分类的知识） |
| 知识库管理 | `/api/v1/knowledge/document/**`（上传/分页/详情/审核/发布/下线/版本/回滚/标签）、`/category/**`、`/tag/**`、`/document/{id}/chunks`、`/chunk/**`、`/parse/**`、`/review/todo`、`/vectorization/{status,backfill,reindex}`、`/dashboard/overview`、`/audit-log/page`、`/collector/{status,run}` |
| 检索与调试 | `/api/v1/knowledge/rag/search`（ADMIN/REVIEWER 白名单召回调试）、`/api/v1/knowledge/rag/es/**`（ES 同步状态与手工补偿，ADMIN） |

鉴权：网关读取 `Authorization: Bearer <token>`（Redis `medical:auth:token:<token>`）与 Nacos `gateway.auth.rules`；白名单仅登录、健康检查与 C 端公开接口（方法级 `permit-rules`）；未命中规则的受保护接口只要求登录，管理写操作要求 ADMIN，越权返回 `403`。

## 五、数据、检索与问答

- **数据表（16 张）**：`sys_user`、`sys_role`、`sys_audit_log`；`medical_category`、`medical_tag`、`medical_document`、`medical_document_file`、`medical_document_parse_task`、`medical_document_review`、`medical_document_tag`、`medical_document_version`、`medical_chunk`；`qa_session`、`qa_message`、`qa_reference`、`qa_feedback`；检索白名单视图 `v_rag_eligible_chunks`。
- **文档处理链路**：上传（MinIO 对象存储 + SHA-256 去重）→ 异步解析（任务轮询）→ 章节切片 → 审核 → 发布（生成版本、进入白名单）→ 向量化（512 维，`embedding_status`）→ 事件/定时补偿同步 ES。
- **RAG 召回**：词法（BM25/IK 医疗词典）与向量（kNN cosine）双路，权重 `0.45 / 0.55`，`minScore=0.12`；ES 为主检索（`RAG_RETRIEVER=es`），故障自动回退 pgvector，并回查 PG 白名单视图过滤；缓存：查询向量缓存 + 召回结果短 TTL 缓存（数据变更时失效）。
- **问答流水线**：问题校验/脱敏/输入安全检测 → RAG 检索 → Prompt 构建（含连续对话）→ 模型调用（DeepSeek，返回真实 `usage`）→ 输出安全检测 → 落库会话与参考资料；Token 消耗统计优先真实 `usage`，历史数据回退估算。
- **Token 统计**：`qa_message` 新增 `prompt_tokens / completion_tokens / total_tokens / model`（`sql/migration/V4__qa_message_token_usage.sql`）。

## 六、安全与合规

- API Key 等凭据只存服务端配置（Nacos / `.env`），不写入前端或小程序代码；
- 不采集姓名、身份证号、病历等敏感信息；对外模型调用前脱敏；紧急症状关键词命中时返回就医提示；
- 知识只展示审核通过、已发布、在有效期内的内容，下线/过期自动移出检索白名单；
- 管理端按角色控制（ADMIN / REVIEWER），网关与后端注解双重校验；生产环境更换默认密码与凭据。

## 七、开发、构建与验收

- **后端**：`D:\git\medical-qa\medical-ai`（Maven 六模块）、`D:\git\medical-qa\medical-qa-gateway`；使用 `D:\medical-qa\bin\jdk-21` 与 `bin\maven-3.9.9` 离线打包，新 jar 同步到 `D:\medical-qa\app\` 后 `docker compose up -d --build --force-recreate <service>`；
- **管理端**：`cd D:\medical-qa\medical-qa-admin && npm run build`（`vue-tsc --noEmit && vite build`，产物同步 `app\admin`）；
- **小程序**：`cd D:\medical-qa\medical-qa-miniprogram && npm run build:mp-weixin`（导入微信开发者工具）与 `npm run build:h5`（同步 `app\h5`）；
- **单元测试**：`mvn test`（全模块 0 失败）；
- **验收脚本**（需 Docker 全栈已启动）：
  `verify-gateway-auth.js`、`verify-deployment.js`、`verify-es.js`、`verify-es-rag.js`、`verify-collector.js`、`verify-phase4.js`、`verify-minio.js`、`verify-miniprogram.js`。
  > 未配置 DeepSeek API Key 时，涉及 `/api/v1/ai/chat` 引用真实雪花 ID 的断言会失败（属预期）；配置后恢复。

## 八、文档索引

| 文档 | 内容 |
|---|---|
| `README.md`（部署根目录） | 启动脚本、配置说明、服务端口、验收、排障 |
| `deployment.md` | Docker 微服务部署速查 |
| `deploy/docker/README.md` | Docker 编排、镜像、FAQ |
| `docs/architecture.md`、`docs/database-design.md`、`docs/api-documentation.md`、`docs/admin.md` | 架构、数据模型、接口、管理端说明 |
| `docs/backend-service-split.md`、`docs/medical-ai-modules-dubbo.md`、`docs/microservice-nacos-gateway.md` | 三微服务拆分、Dubbo 跨模块调用、Nacos 与网关鉴权设计 |
| `docs/elasticsearch-kibana.md`、`docs/es-rag-retriever-plan.md` | ES/Kibana 部署与对话式召回方案与验收 |
| `docs/data-collector.md`、`docs/authoritative-knowledge-catalog.md` | 医疗数据采集后台与权威知识清单 |
| `docs/miniprogram.md`、`docs/minio-storage.md` | 小程序与 MinIO 对象存储说明 |
| `docs/phase2-api-design.md`、`docs/phase2-database-design.md`、`docs/phase3-rag-design.md`、`docs/phase4-ai-qa-design.md` | 历史阶段设计文档（端口示例等为当时单体形态，现网以 README 为准） |
| `docs/performance-load-test-report.md` | 链路测试与百万级 QPS 压测报告与优化方案 |
| `docs/gateway-rate-limit-circuit-breaker-test-report.md`、`docs/gateway-rate-limit-circuit-breaker-test-guide.md` | 网关限流与熔断实测报告（11/11 PASS）与可复跑测试流程 |
| `docs/local-public-access-plan.md` | 本地部署公网/远程访问方案（Tailscale 组网 + 一键脚本 + 安全收敛 + 备选方案对比） |
