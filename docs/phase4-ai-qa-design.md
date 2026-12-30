# 第四阶段：真实 AI 问答工程改造与模型接入设计

> 对应需求文档第十一章「第四阶段：真实 AI 问答」：接入选定的大模型、Prompt 管理、连续对话、参考资料引用、医疗安全审核、问答历史保存、用户反馈。
> 当前已接入 DeepSeek（`medical.ai.provider=deepseek`，参数见 Nacos `medical-qa-mini-service.yaml`）；模型切换只改配置、不改问答业务层代码，模型返回的真实 `usage` 已落库用于 Token 统计。

## 1. 架构与流程

```text
用户提问 /ai/chat
   ↓ 参数校验 → 脱敏 → 输入医疗安全检测
   ↓ QaSessionStore.createOrGet + recentHistory（DB 或内存）
   ↓ 保存 USER 消息（qa_message，雪花 ID）
   ↓ RAG 流水线：混合检索 → HybridRerank → PromptTemplate（系统规则 + 历史对话 + 已审核参考资料）
   ↓ ModelProvider.chat(question, prompt, history)
   │    ├─ mock                  → MockModelProvider（默认，保证离线可验收）
   │    └─ openai-compatible     → OpenAiCompatibleModelProvider（POST /v1/chat/completions）
   ↓ 输出医疗安全检测（MedicalSafetyGuard.checkOutput）
   ↓ 保存 ASSISTANT 消息与 qa_reference 引用
   ↓ 返回 ChatResponse（answer / references / sessionId / messageId / disclaimer / provider）
   ↓ 用户可凭 messageId 调用 POST /api/v1/ai/feedback 提交评分与意见
```

保持不变：`KnowledgeRetriever` / `EmbeddingProvider` / `RerankProvider` / `ModelProvider` 接口、7.1/7.2 原有接口路径与响应字段、第二阶段 38 个端点、第三阶段 RAG 与向量化接口。

## 2. 新增与改动代码

| 模块 | 文件 | 说明 |
|---|---|---|
| 模型 | `ai/OpenAiCompatibleModelProvider.java` | OpenAI 兼容 `/v1/chat/completions` 实现，条件装配 `medical.ai.provider=openai-compatible`；JDK HttpClient，支持 system/user 消息分离、Bearer Key、超时与错误码 `5001` |
| 模型 | `ai/ChatTurn.java`、`ModelProvider.java` | 连续对话历史载体 + `chat(question, prompt, history)` 默认方法（向后兼容） |
| 配置 | `config/AiProperties.java` | 新增 `medical.ai.openai.*`（base-url、api-key、model、temperature、max-tokens、timeout-seconds） |
| 配置 | `config/QaProperties.java` | 新增 `session-store`、`history-turns`、`system-prompt`（可配置 Prompt 系统规则） |
| Prompt | `rag/PromptTemplate.java` | 系统规则可配置 + `【历史对话】` 注入；保留无参构造与旧 `build` 重载 |
| 流水线 | `rag/RagPipeline.java` | 新增 `execute(question, history)` 重载，透传历史给 Prompt 与模型 |
| 持久化 | `service/QaSessionStore.java` | 统一会话存储接口，含 `StoredSession` / `StoredMessage` 与 `recentHistory` |
| 持久化 | `service/DbQaSessionStore.java` | 默认实现（`medical.qa.session-store=db`），落 `qa_session` / `qa_message` / `qa_reference`，主键雪花 ID |
| 持久化 | `service/InMemoryQaSessionStore.java` | 改为 `medical.qa.session-store=memory` 条件装配，供单测与回退 |
| 问答 | `service/impl/QaServiceImpl.java` | 依赖 `QaSessionStore`、加载历史上下文、返回 `messageId` |
| 反馈 | `dto/QaFeedbackRequest.java`、`vo/QaFeedbackVO.java`、`service/QaFeedbackService.java`、`controller/QaFeedbackController.java` | 反馈提交/查询/管理端列表，落 `qa_feedback` |
| 安全 | `security/AuthInterceptor.java` | 仅 `/api/v1/ai/feedback/list` 增加 `ADMIN` 鉴权；提交与按消息查询与 `/ai/chat` 同级别免鉴权 |
| 响应 | `vo/ChatResponse.java` | 新增 `messageId` 字段（null 时 Jackson 不输出，不影响旧客户端） |
| 错误码 | `common/ResultCode.java` | 新增 `MESSAGE_NOT_FOUND(4005)` |

## 3. 配置速查（application.yml / config/deploy.json）

| 配置项 | 环境变量 | 默认值 | 说明 |
|---|---|---|---|
| `medical.ai.provider` | `AI_PROVIDER` | `mock` | `mock` \| `openai-compatible` |
| `medical.ai.openai.base-url` | `AI_BASE_URL` | `http://127.0.0.1:11434/v1` | 兼容 Ollama / DeepSeek / 通义 / OpenAI |
| `medical.ai.openai.api-key` | `AI_API_KEY` | 空 | 仅后端保存，禁止写入小程序或管理后台 |
| `medical.ai.openai.model` | `AI_MODEL` | `qwen2.5` | 具体模型名由服务端决定 |
| `medical.ai.openai.temperature` | `AI_TEMPERATURE` | `0.3` | 科普回答取较低随机性 |
| `medical.ai.openai.max-tokens` | `AI_MAX_TOKENS` | `1024` | 单次最大生成长度 |
| `medical.ai.openai.timeout-seconds` | `AI_TIMEOUT_SECONDS` | `60` | 调用超时 |
| `medical.qa.session-store` | `QA_SESSION_STORE` | `db` | `db` \| `memory` |
| `medical.qa.history-turns` | `QA_HISTORY_TURNS` | `3` | 注入 Prompt 的最近对话轮数 |
| `medical.qa.system-prompt` | — | 内置医疗安全规则 | 可覆盖系统 Prompt |

## 4. 激活真实大模型的步骤（不改 Java 代码）

以本地 Ollama 为例：

```bat
ollama serve
ollama pull qwen2.5:3b
```

编辑 `D:\medical-qa\config\deploy.json` 的 `chat` 段：

```json
"chat": {
  "provider": "openai-compatible",
  "base-url": "http://127.0.0.1:11434/v1",
  "api-key": "",
  "model": "qwen2.5:3b",
  "temperature": 0.3,
  "max-tokens": 1024,
  "timeout-seconds": 60,
  "session-store": "db",
  "history-turns": 3
}
```

修改 Nacos `medical-qa-mini-service.yaml` 后重启 `medical-qa-mini-service` 容器生效。当前默认 DeepSeek：`base-url` 为 `https://api.deepseek.com/v1`、`model` 为 `deepseek-chat`，`api-key` 填服务端密钥（`AI_API_KEY` 占位或 Nacos 手填，勿写入前端）。

## 5. 接口清单

| 方法 | 路径 | 鉴权 | 说明 |
|---|---|---|---|
| POST | `/api/v1/ai/chat` | 免鉴权 | 返回 `answer`、`references`、`sessionId`、`messageId`、`provider`、`disclaimer`、`blocked` |
| GET | `/api/v1/ai/history?limit=20` | 免鉴权 | 数据库会话历史（按创建时间倒序） |
| GET | `/api/v1/ai/session/{id}` | 免鉴权 | 会话详情与消息/引用；不存在返回 `4004` |
| DELETE | `/api/v1/ai/session/{id}` | 免鉴权 | 删除会话及级联消息/引用 |
| POST | `/api/v1/ai/feedback` | 免鉴权 | `{messageId, rating(0~5), comment?}`，消息不存在返回 `4005`，返回反馈 ID |
| GET | `/api/v1/ai/feedback?messageId=...` | 免鉴权 | 查询某条回答的反馈列表 |
| GET | `/api/v1/ai/feedback/list?limit=50` | `ADMIN` | 管理端近期反馈列表 |

## 6. 医疗安全与隐私

- 双层防护：`MedicalSafetyGuard` 输入脱敏/拒答与输出检测 + 可配置 Prompt 系统规则；真实模型输出同样经过 `checkOutput`，命中风险词时回退为「资料不足」安全答复。
- 资料不足时 Prompt 明确要求模型说明「资料不足、不得编造」；所有回答附加 `medical.qa.disclaimer`。
- `qa_session` / `qa_message` / `qa_reference` / `qa_feedback` 只保存雪花 ID 关联与文本内容，**不存储患者身份信息**。
- API Key 只经后端环境变量或 `config/deploy.json` 注入，前端无任何密钥。

## 7. 验收

1. 单元测试：`mvn clean package`，`Phase4ContractTest`（8 项，含本地 HttpServer 模拟 `/v1/chat/completions` 全链路与 404 错误码映射）+ 既有 42 项，共 50 项通过。
2. 联调验收（后端 + PostgreSQL 运行时）：`node D:\medical-qa\scripts\verify-phase4.js`，覆盖 `/ai/chat` 雪花 ID `messageId`、`/ai/history`、`/ai/session/{id}`、连续对话、反馈提交/查询与管理端鉴权。
