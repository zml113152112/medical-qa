# 部署与验收说明（Docker 微服务模式）

> 当前现网仅以 **Docker 微服务模式** 运行（旧原生便携模式与单体 jar 已移除）。启动入口、配置项与验收结果以 `D:\medical-qa\README.md` 与 `deploy\docker\README.md` 为准，本文为速查版。

## 1. 运行形态

| 组件 | 说明 |
|---|---|
| 编排 | `deploy/docker/docker-compose.yml`（构建上下文 `D:\medical-qa`，镜像走华为云 DDN 代理） |
| 常驻容器（13） | `gateway`(8088) / `medical-qa-admin-service`(8081) / `medical-qa-mini-service`(8082) / `medical-qa-knowledge-service`(8083 + Dubbo 20883) / `nacos`(8848/8849) / `postgres`(5432) / `redis`(6379) / `minio`(9000/9001) / `embedding`(8090) / `elasticsearch`(9200) / `kibana`(5601) / `admin-web`(5173) / `h5-web`(5174) |
| 一次性任务 | `nacos-init`（发布 4 份 Nacos 配置）、`es-init`（ES 管道/模板/索引/Data View） |
| 配置源 | `deploy/docker/.env`（端口/凭据/开关）+ `nacos-config/*.yaml`（4 份 Nacos 托管配置） |
| 数据 | `postgres-data` / `minio-data` / `nacos-data` / `es-data` 等命名卷 + 宿主挂载 `data\collector\inbox`（采集投稿箱） |
| 对外入口 | 网关 `http://localhost:8088`（API 唯一入口；后端 8081/8082/8083 不对宿主暴露）、管理后台 `5173`、H5 `5174`、Nacos `8849`、Kibana `5601` |

## 2. 启动与停止

```bat
:: 宿主机根目录
Docker启动.bat          :: 等价于 cd deploy\docker && docker compose up -d --build
Docker停止.bat          :: docker compose down（保留数据卷）
Docker状态.bat
Docker健康检查.bat
```

```bash
cd D:/medical-qa/deploy/docker
docker compose ps
docker compose logs -f --tail=100 medical-qa-knowledge-service
docker compose restart medical-qa-mini-service
```

首次启动顺序：`nacos → nacos-init → knowledge/admin → mini → gateway → admin-web/h5-web`，以及 `postgres / redis / minio / embedding`；检索支线 `elasticsearch → kibana → es-init` 不阻塞业务链路。

## 3. 配置与变更

- 修改 `.env` 后执行 `docker compose up -d`（或重建受影响容器）生效；Nacos 配置由 `node scripts/init-nacos-config.js` 发布或直接在 Nacos 控制台（`http://localhost:8849`）编辑发布（`medical-qa-mini-service.yaml` 中手填的 `api-key` 会被脚本保留）。
- 同步大模型：DeepSeek 配置位于 `nacos-config/medical-qa-mini-service.yaml`（`provider: ${AI_PROVIDER:deepseek}`、`base-url: https://api.deepseek.com/v1`、`model: deepseek-chat`、`api-key`），未配置 Key 时 `/api/v1/ai/chat` 返回 `5001` 并给出配置位置提示。
- 数据库迁移：`sql/migration/` 下的 `V1~V4` 在空 `postgres-data` 卷首次启动时自动执行；已有库增量迁移用 `psql` 手工执行（如 `V4__qa_message_token_usage.sql`）。

## 4. 验收脚本（需服务已启动）

```bat
node D:\medical-qa\scripts\verify-gateway-auth.js
node D:\medical-qa\scripts\verify-deployment.js
node D:\medical-qa\scripts\verify-es.js
node D:\medical-qa\scripts\verify-es-rag.js
node D:\medical-qa\scripts\verify-collector.js
node D:\medical-qa\scripts\verify-phase4.js
node D:\medical-qa\scripts\verify-minio.js
node D:\medical-qa\scripts\verify-miniprogram.js
```

> 未配置 DeepSeek API Key 时，涉及 `/api/v1/ai/chat` 引用的断言会失败（其余通过），属预期。

## 5. 常见问题

| 现象 | 原因与处理 |
|---|---|
| 容器起不来 / 依赖超时 | 确认 Docker Desktop 已启动；镜像已在本机缓存；首次构建走 `swr.cn-north-4.myhuaweicloud.com/ddn-k8s` 代理 |
| 宿主端口被占用 | 修改 `deploy/docker/.env` 的 `PORT_*` 后 `docker compose up -d` |
| Nacos 反复重启 | Nacos 3.x 强制校验 `NACOS_AUTH_TOKEN` / `NACOS_AUTH_IDENTITY_KEY` / `NACOS_AUTH_IDENTITY_VALUE` |
| 管理端/H5 接口 502 | Nginx 缓存旧上游配置，`docker compose restart admin-web h5-web` |
| 模型维度不一致 | 更换 Embedding 模型需同步迁移向量列并调用 `POST /api/v1/knowledge/vectorization/reindex`（ADMIN 令牌） |

## 6. 安全与合规

- 任何 API Key 只放在 Nacos / `.env` 服务端配置，不写入管理端或小程序前端代码；
- 不采集不必要的患者敏感信息，调用外部模型前脱敏；
- 知识必须审核通过且发布后才参与检索（`v_rag_eligible_chunks` 白名单），过期/下线自动排除；
- 生产环境替换默认管理员密码、数据库密码、MinIO 凭据。
