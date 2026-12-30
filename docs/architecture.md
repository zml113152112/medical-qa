# 系统架构设计（当前：Docker 微服务模式）

> 早期“模块化单体（medical-qa-server）”“原生便携模式”等架构说明已过时并删除；现网以 Docker 微服务模式运行，部署与启动见根目录 `README.md`。

## 1. 总体架构

```text
管理后台（Vue3 + TS，Nginx 5173）     小程序 H5（uni-app，Nginx 5174；微信产物构建后导入微信开发者工具）
                │                                   │
                └────────── /api ───────────────────┘
                             ▼
              Spring Cloud Gateway 8088（唯一对外入口）
              · 登录保护（Redis 共享令牌 medical:auth:token:<token>）
              · 方法级白名单 permit-paths / permit-rules
              · 角色规则 gateway.auth.rules（Nacos 下发）→ 403；CORS
                │  lb:// 服务发现与负载均衡（Nacos）
   ┌────────────┼──────────────────────────────┬──────────────────────────────────┐
 admin-service(8081)                  mini-service(8082)                 knowledge-service(8083)
 登录/用户/系统/Token 统计              AI 问答/会话/反馈/安全审核/DeepSeek     知识库/切片/审核/发布/向量化/RAG/采集
   │                                    │   Dubbo 20883 召回                 │
   └──────────────────────────┬─────────┴───────────────┬────────────────────┬──────────────┘
                     PostgreSQL 16 + pgvector       Redis 7              MinIO          Embedding(8090, BGE 512维)
                      （唯一真源，16 张表 + 白名单视图 v_rag_eligible_chunks）        │
                                                                                      ▼
                                                      Elasticsearch 8.17（读副本：IK+医疗词典，BM25+kNN）+ Kibana 8.17
```

## 2. 模块与工程结构

| 模块 | 工程位置 | 职责 |
|---|---|---|
| 后端父工程 | `D:\git\medical-qa\medical-ai`（部署参考副本 `D:\medical-qa\medical-ai`） | Maven 六模块：`medical-ai-common`、`medical-ai-entity`、`medical-ai-dubbo`、`medical-ai-admin-service`、`medical-ai-mini-service`、`medical-ai-knowledge-service` |
| 网关 | `D:\git\medical-qa\medical-qa-gateway`（副本内含于 `medical-ai\medical-qa-gateway`） | 路由（admin/mini/knowledge/admin-feedback）、鉴权过滤器、白名单与角色规则 |
| 管理端 | `D:\medical-qa\medical-qa-admin` | Vue3 + TypeScript + Element Plus + Pinia；`tsc` 类型检查 + Vite 构建 → `app\admin` |
| 小程序 | `D:\medical-qa\medical-qa-miniprogram` | uni-app + Vue3 + Vite；`build:mp-weixin` → 微信开发者工具导入；`build:h5` → `app\h5` |
| 语义服务 | `D:\medical-qa\medical-ai\embedding-service`（镜像构建源 `app\embedding-service` + `app\models`） | FastAPI + ONNX Runtime，`BAAI/bge-small-zh-v1.5`，512 维，OpenAI 兼容 `/v1/embeddings` |

服务边界：admin 管用户/登录/系统/Token 统计；mini 管问答、会话、反馈、安全审核与模型调用；knowledge 管知识库文档/切片/审核/发布/向量化/RAG 召回/采集。mini 召回 knowledge 通过 **Dubbo**（`KnowledgeRetrievalDubboService`，端口 20883，Nacos 注册），不再提供 HTTP 内部接口。三服务共用 PostgreSQL 实例并按域分表；登录令牌写 Redis（admin 写、网关与 mini/knowledge 读）；`@RequireRole` 与网关规则构成双重校验。

## 3. 数据与检索

- **PostgreSQL** 为唯一真源：16 张业务表 + 白名单视图 `v_rag_eligible_chunks`（只暴露已发布、审核通过、有效期内且分类启用的切片）。
- **MinIO** 保存原始文档对象（内容寻址 `yyyyMM/<sha256>.<ext>`），DB 只存定位符；`KNOWLEDGE_STORAGE=minio`（可切 `local`）。
- **Elasticsearch** 为检索副本：写别名 `medical_chunk_write` / 读别名 `medical_chunk_read`；管道清洗 + IK 医疗词典；`RAG_RETRIEVER=es` 时召回走 BM25 + kNN 双路（权重 0.45 / 0.55，minScore 0.12），ES 故障自动回退 pgvector；文档变更事件 + 定时补偿同步。
- **缓存**：查询向量缓存（Redis，SHA256 键）与召回结果短 TTL 缓存（数据变更时版本号失效）。

## 4. 问答与安全

- 问答链路：问题校验 → 脱敏 → 输入安全检测 → RAG 召回（含连续对话历史）→ Prompt 构建 → 模型调用（默认 DeepSeek，`chatWithUsage` 解析真实 usage）→ 输出安全检测（异常拒答）→ 会话/消息/引用落库（token 用量写入 `qa_message`）。
- 医疗安全：`MedicalSafetyGuard`（输入/输出检测、紧急症状提示）、`SensitiveInfoMasker` 脱敏、`PromptTemplate` 约束（不诊断/不开处方/不给剂量/资料不足说明）、所有回答附科普声明。
- 凭据与权限：API Key 仅存服务端（Nacos/.env），网关最小白名单 + 角色规则，管理端按 ADMIN/REVIEWER 控制。

## 5. 部署与运行

13 个常驻容器 + 2 个初始化任务（`nacos-init`、`es-init`），全部由 `deploy/docker/docker-compose.yml` 编排，入口与配置见 `README.md` 与 `deploy/docker/README.md`。旧原生便携模式与单体进程已移除，`bin/` 仅保留 `jdk-21` 与 `maven-3.9.9` 供本地源码构建。
