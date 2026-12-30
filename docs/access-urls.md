# 访问地址与账号密码汇总（不含小程序）

> 更新：2026-12-27 · 环境：`D:\medical-qa` 本机 Docker 全栈（13 个业务容器 + 本地 CI）
> 说明：`localhost` 与 `127.0.0.1` 等价；地址与登录凭据均已实测可访问。本文不含小程序端（H5 `5174`）及小程序相关入口。
> 安全提示：本文件含明文凭据，仅限本机/内部使用，不要提交到 Git 或公开分享。

## 1. 业务入口

| 用途 | 地址 | 说明 |
|---|---|---|
| 管理后台 | http://localhost:5173/ | Vue3 + TypeScript 管理端，登录页 `/#/login` |
| 网关 API 入口 | http://localhost:8088/api/v1/... | 所有业务接口统一经 Spring Cloud Gateway |
| 网关健康检查 | http://localhost:8088/api/v1/system/health | 返回 HTTP 200 |
| 接口文档（Swagger） | http://localhost:8088/swagger-ui/index.html | 经网关访问 |
| 管理端 API 代理 | http://localhost:5173/api/v1/... | 管理端 nginx 转发到网关 8088 |

> 三个微服务仅容器内网可用、不对外暴露：admin-service `8081`、mini-service `8082`、knowledge-service `8083`（Dubbo `20883`）。

> **远程 / 团队访问（无域名、无公网 IP）**：按 `docs/local-public-access-plan.md` 用 Tailscale 组网；本机 Tailscale 已登录，节点地址 **`<TAILSCALE_NODE_IP>`**，把上面 `localhost` 换成该地址、端口不变：管理端 `http://<TAILSCALE_NODE_IP>:5173/`、H5 `http://<TAILSCALE_NODE_IP>:5174/`、网关健康检查 `http://<TAILSCALE_NODE_IP>:8088/api/v1/system/health`、管理端反代 API `http://<TAILSCALE_NODE_IP>:5173/api/v1/...`。成员设备需登录同一 tailnet；不要在公网直接暴露下方第 2 节中间件端口。

## 2. 检索与数据服务

| 用途 | 地址 | 说明 |
|---|---|---|
| Kibana | http://localhost:5601/ | 中文界面；Discover 可选 Data View `medical_chunk_read`（知识切片）、`medical_search_event_read`（搜索事件）、`medical_audit_event_read`（平台操作日志） |
| Elasticsearch | http://localhost:9200/ | RAG 双路召回（BM25 + kNN）；别名 `medical_chunk_read` / `medical_chunk_write` |
| 语义向量服务 | http://localhost:8090/health | BGE-small-zh 512 维；兼容 `/v1/embeddings` |
| MinIO 控制台 | http://localhost:9001/ | S3 API：`http://localhost:9000` |
| Nacos 控制台 | http://localhost:8849/ | API / 注册中心 `8848`，gRPC `9848` |
| PostgreSQL | `127.0.0.1:5432` | 库 `medical_qa`（非 HTTP） |
| Redis | `127.0.0.1:6379` | 缓存、登录令牌、查询向量缓存、召回缓存（非 HTTP） |

## 3. 账号与密码

### 3.1 需要登录的服务

| 服务 | 地址 | 账号 | 密码 | 备注 |
|---|---|---|---|---|
| 管理后台 | http://localhost:5173/ | `admin` | `CHANGE_ME_ADMIN_PASSWORD` | 管理员（ADMIN）；来源 `config/deploy.json` 的 `admin` |
| 本地 Gitea | http://127.0.0.1:3000/ | `localadmin` | `CHANGE_ME_GITEA_PASSWORD` | Gitea 网页与 Git 推送同一账号；见 `local-ci/credentials.txt` |
| 本地 Jenkins | http://127.0.0.1:8095/ | `admin` | `CHANGE_ME_JENKINS_PASSWORD` | 任务 `medical-qa`；见 `local-ci/credentials.txt` |
| MinIO 控制台 | http://localhost:9001/ | `CHANGE_ME_MINIO_ACCESS_KEY` | `CHANGE_ME_MINIO_SECRET_KEY` | `access_key` / `secret_key`；S3 API 9000 同凭据，桶 `medical-knowledge` |
| PostgreSQL | `127.0.0.1:5432` | `medical_qa` | `CHANGE_ME_DB_PASSWORD` | 库 `medical_qa`；来源 `config/deploy.json` / `.env` 的 `DB_USER` / `DB_PASSWORD` |
| 语义向量服务 | http://127.0.0.1:8090/ | — | 令牌见 `deploy/docker/.env` 的 `EMBEDDING_API_KEY` | 调 `/v1/embeddings` 时作为 `Authorization: Bearer <令牌>`；仅绑定本机回环，未带令牌返回 401 |

### 3.2 无需登录 / 未启用认证

| 服务 | 地址 | 状态 |
|---|---|---|
| Redis | `127.0.0.1:6379` | 未设置 `requirepass`，无密码 |
| Elasticsearch | http://localhost:9200/ | 未启用安全认证 |
| Kibana | http://localhost:5601/ | 无登录，直连 ES |
| Nacos 控制台 | http://localhost:8849/ | `NACOS_AUTH_ENABLE=false`，无需登录 |

### 3.3 运行时令牌与外部模型

| 项 | 值 | 说明 |
|---|---|---|
| Jenkins 构建触发令牌 | `CHANGE_ME_JENKINS_JOB_TOKEN` | `POST http://127.0.0.1:8095/job/medical-qa/build?token=...`；也可用 `JENKINS_JOB_TOKEN` |
| Nacos 服务间鉴权 | `NACOS_AUTH_TOKEN=CHANGE_ME_NACOS_AUTH_TOKEN`<br>`NACOS_AUTH_IDENTITY_KEY=medical-qa-server`<br>`NACOS_AUTH_IDENTITY_VALUE=CHANGE_ME_NACOS_AUTH_IDENTITY_VALUE` | 当前认证关闭，仅服务端配置备用 |
| DeepSeek API Key | **未填写** | 到 Nacos `medical-qa-mini-service.yaml` 的 `api-key` 填入后重启 `medical-qa-mini-service` |

> 凭据文件位置：`D:\medical-qa\config\deploy.json`、`D:\medical-qa\deploy\docker\.env`、`D:\medical-qa\local-ci\credentials.txt`（均不入 Git）。

## 4. CI / CD 本地服务

| 用途 | 地址 | 说明 |
|---|---|---|
| 本地 Gitea | http://127.0.0.1:3000/localadmin/medical-qa | 本地 Git 仓库；SSH 端口 `2222` |
| Jenkins | http://127.0.0.1:8095/ | 任务 `medical-qa`，由 Gitea Webhook 自动触发 |
| Jenkins Agent 日志 | `D:\medical-qa\ci-workspace\jenkins-agent.log` | 文件路径 |
| CI 凭据汇总 | `D:\medical-qa\local-ci\credentials.txt` | Gitea / Jenkins 账号密码与触发令牌（不入库） |

## 5. 常用业务接口

| 接口 | 方法与地址 |
|---|---|
| 登录（获取 Bearer 令牌） | `POST http://localhost:8088/api/v1/auth/login`（body：`{"username":"admin","password":"CHANGE_ME_ADMIN_PASSWORD"}`） |
| 公开搜索 | `GET http://localhost:8088/api/v1/knowledge/public/search?keyword=高血压&pageSize=10` |
| 分类树 | `GET http://localhost:8088/api/v1/knowledge/public/categories` |
| 双路 RAG 检索 | `GET http://localhost:8088/api/v1/knowledge/rag/search?question=痛风患者血尿酸控制在多少&topK=5`（需 `Authorization: Bearer <token>`） |
| AI 问答 | `POST http://localhost:8088/api/v1/ai/chat`（JSON：`{"question":"..."}`） |
| Token 消耗统计 | `GET http://localhost:8088/api/v1/system/token/usage?days=7`（仅 ADMIN） |
| Token 计算 | `POST http://localhost:8088/api/v1/system/token/count`（仅 ADMIN） |

> 除公开接口外，管理端接口需要 ADMIN 令牌；RAG 检索、Token 统计需登录后携带 Bearer 令牌调用。

## 6. 运维备注

- 业务入口统一使用 `localhost`；Gitea 与 Jenkins 仅绑定回环地址，只能本机访问。
- PostgreSQL / Redis 为 TCP 端口，不是 HTTP 地址。
- 小程序端（含 H5 `5174`）不在本文范围。
- 密码仅在本机部署文件中保存：`config\deploy.json`、`deploy\docker\.env`、`local-ci\credentials.txt`。

## 7. 连通性速查命令

```bash
# 网关健康
curl -fsS http://localhost:8088/api/v1/system/health

# 管理后台入口
curl -s -o /dev/null -w "HTTP %{http_code}\n" http://localhost:5173/

# 管理端登录自测（admin / CHANGE_ME_ADMIN_PASSWORD）
curl -s -X POST http://localhost:8088/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"CHANGE_ME_ADMIN_PASSWORD"}'

# Kibana / ES
curl -s -o /dev/null -w "HTTP %{http_code}\n" http://localhost:5601/
curl -fsS http://localhost:9200/_cluster/health

# Jenkins / Gitea
curl -s -o /dev/null -w "HTTP %{http_code}\n" http://127.0.0.1:8095/login
curl -s -o /dev/null -w "HTTP %{http_code}\n" http://127.0.0.1:3000/
```
