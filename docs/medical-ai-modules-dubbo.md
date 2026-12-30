# medical-ai 多模块工程与 Dubbo 跨模块调用改造（2026-12-25）

> 范围：`D:\git\medical-qa\medical-ai`（开发源码，替换原 `medical-qa-backend`）→ `D:\medical-qa\medical-ai`（部署参考副本）
> 部署：`D:\medical-qa\app\medical-ai-*-service-1.0.0.jar` → `D:\medical-qa\deploy\docker\docker-compose.yml`
> 关联文档：`docs/backend-service-split.md`（上一阶段三服务拆分）、`docs/microservice-nacos-gateway.md`（Nacos + 网关）

## 1. 改造目标

1. **标准 IDEA Maven 多模块布局**：以 `medical-ai` 作为工程根目录（打开根 `pom.xml` 即识别全部模块），其他服务模块通过 `<parent>` 依赖根 pom；不再使用 `medical-qa-backend` 目录。
2. **实体/固定内容独立成模块**：`medical-ai-entity` 集中维护全部实体（`@TableName`）、DTO、VO 以及跨服务模型 `KnowledgeCandidate`，供其他模块直接依赖，避免同类实体在多个服务重复定义。
3. **跨模块调用统一走 Dubbo**：新增 `medical-ai-dubbo` 维护模块（RPC 接口 + 版本/超时/分组常量 + 契约守护测试）；mini-service 以 `@DubboReference` 调用 knowledge-service 提供的 `@DubboService`，替换原来的内部 HTTP 接口。
4. **新增 Dubbo 维护模块**：`medical-ai-dubbo` 作为新增跨模块 RPC 的唯一入口（接口契约、常量、契约测试、维护说明）。

## 2. 新工程结构（`D:\git\medical-qa\medical-ai`）

```text
medical-ai/                              ← 父工程 com.medical:medical-ai:1.0.0（packaging=pom）
├── pom.xml                              ← 统一依赖管理：Spring Boot 3.5.6 parent、Spring Cloud 2025.0.0、
│                                          SCA 2025.0.0.0、Dubbo 3.3.8（仅显式管理两个 starter）
├── README.md                            ← 模块说明 / 构建命令 / Dubbo 维护流程
├── medical-ai-common/                   ← 公共基础 jar（23 → 22 类：KnowledgeCandidate 迁出）
│   └── src/main/java/com/medical/{common,config,security,utils}
├── medical-ai-entity/                   ← 数据模型 jar（64 个类）
│   ├── src/main/java/com/medical/entity  （17 个 @TableName 实体）
│   ├── src/main/java/com/medical/dto     （18 个请求/表单 DTO）
│   ├── src/main/java/com/medical/vo      （28 个响应 VO）
│   └── src/main/java/com/medical/ai/KnowledgeCandidate.java
├── medical-ai-dubbo/                    ← Dubbo 契约与维护 jar（3 个类）
│   ├── src/main/java/com/medical/dubbo/api/KnowledgeRetrievalDubboService.java
│   ├── src/main/java/com/medical/dubbo/constant/DubboConstants.java
│   └── src/test/java/com/medical/dubbo/DubboContractTest.java
├── medical-ai-admin-service/            ← 可执行 jar（8081，容器内 expose）
├── medical-ai-mini-service/             ← 可执行 jar（8082 + Dubbo 20882，Dubbo 消费方）
└── medical-ai-knowledge-service/        ← 可执行 jar（8083 + Dubbo 20883，Dubbo 提供方）
```

### 2.1 模块依赖关系

```text
medical-ai (parent pom)
   ▲            ▲              ▲                ▲                 ▲
   │            │              │                │                 │
common ◄── entity ◄── dubbo ◄── mini-service   admin-service    knowledge-service
   ▲           ▲          ▲                     (common+entity)  (common+entity+dubbo)
   └───────────┴──────────┴── 三个服务均通过父 pom 继承版本，并依赖 common / entity（mini、knowledge 另依赖 dubbo）
```

- 父 pom `dependencyManagement` 统一管理：Spring Cloud BOM、Spring Cloud Alibaba BOM、`dubbo-spring-boot-starter:3.3.8`、`dubbo-nacos-spring-boot-starter:3.3.8`、内部三个模块版本。
- **没有导入 `dubbo-bom`**：其会连带管理 Spring 5 与旧版三方依赖，覆盖 Spring Boot 3.5.6 的 Spring 6.2.11（首轮编译即报 `NoResourceFoundException`/`javax.servlet.ServletException` 找不到），因此只显式管理两个用到的 Dubbo starter。
- 运行期服务名/容器名/Nacos dataId/网关 `lb://` 仍为 `medical-qa-*-service`，仅 Maven artifactId 与 jar 文件名改为 `medical-ai-*-service-1.0.0.jar`（避免影响既有注册发现与网关路由）。

### 2.2 各模块职责与依赖

| 模块 | 依赖 | 内容 |
|---|---|---|
| `medical-ai-common` | Web / Validation / Redis / MyBatis-Plus / springdoc | `Result`/`ResultCode`/`PageResult`/`BusinessException`/`GlobalExceptionHandler`、`AuthInterceptor` + `TokenResolver` + `RedisTokenResolver`、`MedicalSafetyGuard`、配置属性（`KnowledgeProperties`/`QaProperties`/`SecurityProperties`）、`WebMvcConfig`/`OpenApiConfig`/`MybatisPlusConfig`、`JsonbStringTypeHandler`/`VectorStringTypeHandler`、工具类 |
| `medical-ai-entity` | common、mybatis-plus-annotation、jakarta.validation-api | 实体 17（知识库 12 + admin 3 + mini 4，`QaFeedback` 去重 1 份）；DTO 18；VO 28（`QaFeedbackVO` 去重 1 份）；`KnowledgeCandidate` |
| `medical-ai-dubbo` | entity、junit（test） | `KnowledgeRetrievalDubboService` 接口、`DubboConstants` 常量、`DubboContractTest` 契约测试；不依赖 Dubbo 运行时（纯契约 jar，provider/consumer 各自引入 starter） |
| `medical-ai-admin-service` | common、entity | 登录/登出/当前用户、用户角色初始化、系统信息/健康、管理端反馈审核；不参与 Dubbo（令牌校验共享 Redis） |
| `medical-ai-mini-service` | common、entity、dubbo、Dubbo starter、Nacos discovery/config | AI 问答、会话历史、反馈提交、Prompt/LLM/安全审核；`DubboKnowledgeRetrievalClient` 消费召回 |
| `medical-ai-knowledge-service` | common、entity、dubbo、Dubbo starter、Nacos discovery/config、PDFBox/POI/jsoup/MinIO | 知识库全部域能力；`KnowledgeRetrievalDubboServiceImpl` 暴露召回；已移除 `/internal/**` HTTP 接口 |

## 3. 实体模块 `medical-ai-entity`

- **迁入内容**（包名全部保持原样，因此各服务既有 `import com.medical.entity.*` / `com.medical.dto.*` / `com.medical.vo.*` / `com.medical.ai.*` 零改动）：
  - 实体：`Knowledge*`（`MedicalCategory`、`MedicalDocument`、`MedicalDocumentVersion`、`MedicalChunk`、`MedicalTag`、`MedicalDocumentTag`、`MedicalDocumentFile`、`MedicalDocumentParseTask`、`MedicalDocumentReview`、`RagEligibleChunk`、`SysAuditLog` 等）+ `SysUser`、`SysRole`、`QaFeedback`（admin/mini 完全一致，合并 1 份）+ `QaSession`、`QaMessage`、`QaReference`。
  - DTO：`LoginRequest`、`ChatRequest`、`QaFeedbackRequest`、知识库 15 个请求/查询表单（含 `DocumentUploadForm`）。
  - VO：管理端 5、小程序 6、知识库 19（`QaFeedbackVO` admin/mini 合并 1 份）。
  - `KnowledgeCandidate`：从 common 迁入 `com.medical.ai`（同包名），由 record 改为**可序列化 POJO**（见 4.3）。
- **依赖**：`medical-ai-common`（复用 `JsonbStringTypeHandler` 供 `MedicalChunk`/`RagEligibleChunk` 的 `@TableField(typeHandler=...)`）、`mybatis-plus-annotation`（`@TableName`/`@TableId`/`@TableField`）、`jakarta.validation-api`（DTO 约束注解）。
- **兼容性**：MyBatis-Plus `@MapperScan("com.medical.mapper")`、`type-aliases-package: com.medical.entity`、Mapper XML 均不变；`KnowledgeTableMappingTest`、`Phase2ContractTest` 等对实体/接口的反射断言全部沿用。
- **为什么把 DTO/VO 也放进来**：它们属于"固定数据结构"，不依赖 Spring 容器与业务 Service，集中后其他模块（含未来的新服务、Dubbo 契约）可直接复用；服务模块因此只剩 `controller / service / mapper / config / ai(rag)` 等行为代码。

## 4. Dubbo 跨模块调用

### 4.1 架构与调用链

```text
mini-service (172.18.0.12, 8082 / Dubbo 20882)          knowledge-service (172.18.0.9, 8083 / Dubbo 20883)
┌──────────────────────────────────────────┐            ┌──────────────────────────────────────────────┐
│ AiChatController / QaServiceImpl          │            │ RagRetrievalService                           │
│   └─ RagPipeline.execute(question,hist)   │            │   （KnowledgeRetriever → RerankProvider）      │
│        └─ KnowledgeRetrievalClient         │            │        ▲                                      │
│             └─ DubboKnowledgeRetrievalClient│           │        │ constructor inject                   │
│                  @DubboReference(1.0.0,    │            │ KnowledgeRetrievalDubboServiceImpl             │
│                    group=medical-ai,       │  dubbo://  │   @DubboService(timeout=10000)                │
│                    timeout=10000, retries=0)│ 172.18.0.9 │   retrieve(question, topK) / ping()          │
│                         │                  │  :20883    │        │                                      │
│                         └────── RPC ───────┼───────────►│        └─ return ArrayList<KnowledgeCandidate>│
│                  catch → WARN + List.of()  │            │                                              │
│        PromptTemplate → ModelProvider →    │            │ 注册 Nacos：                                  │
│        MedicalSafetyGuard → 会话落库        │            │ providers:com.medical.dubbo.api.              │
└──────────────────────────────────────────┘            │ KnowledgeRetrievalDubboService:1.0.0:medical-ai│
                                                         └──────────────────────────────────────────────┘
```

- **协议**：`dubbo`（TCP + Hessian2），provider 端口 `20883`，consumer 占位端口 `20882`；仅容器网络内 `expose`，不映射宿主机。
- **注册中心**：复用 Nacos 3.0.3，`dubbo.registry.address=nacos://${NACOS_SERVER_ADDR:...}:8848`，`register-mode: interface`。provider 注册键：`providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai`，实例 `172.18.0.9:20883`；consumer 日志确认 `Available Invokers : 172.18.0.9:20883`。
- **Nacos 客户端版本统一**：`dubbo-nacos-spring-boot-starter` 自带 `nacos-client 2.5.2`，与 SCA 2025.0.0.0 的 `nacos-client 3.0.3` 冲突；在两个服务的 pom 中排除 Dubbo starter 的 `nacos-client`，统一使用 SCA 的 3.0.3（实机注册/订阅/推送均正常，jar 内仅 `nacos-client-3.0.3.jar`）。
- **治理**：provider `timeout=10000`；consumer `timeout=10000 / retries=0 / check=false`（只读召回不重试、provider 未就绪不阻塞启动）。消费端任何异常（无提供者、超时、序列化等）捕获后 `WARN` 并返回空列表，问答降级为「资料不足」。
- **启动装配与测试隔离**：
  - 启动类**不再**标注 `@EnableDubbo`；knowledge 用 `DubboProviderConfig`（`@EnableDubbo(scanBasePackages="com.medical.dubbo.provider")`），mini 用 `DubboConsumerConfig`（`@EnableDubbo`），两者均带 `@ConditionalOnProperty(name="medical.dubbo.enabled", havingValue="true", matchIfMissing=true)`。
  - 测试 profile：`dubbo.enabled=false` + `medical.dubbo.enabled=false` + mini `medical.knowledge.client=stub`，单测不连接 Nacos、不监听 20882/20883；`MedicalKnowledgeApplicationTests` 以 `new KnowledgeRetrievalDubboServiceImpl(ragRetrievalService)` 验证委托与 `ping()`。

### 4.2 `medical-ai-dubbo` 契约

```java
public interface KnowledgeRetrievalDubboService {
    List<KnowledgeCandidate> retrieve(String question, int topK);  // 空问题 → 空列表；topK<=0 默认 3，最大 10
    String ping();                                                // "medical-qa-knowledge-service/dubbo/1.0.0"
}
```

`DubboConstants` 维护：接口名、版本 `1.0.0`、分组 `medical-ai`、超时 `10000ms`、重试 `0`、默认 `topK=3`、协议 `dubbo`、端口 `20883/20882`、应用名。provider/consumer 注解全部引用常量，避免版本号散落。

**新增跨模块 RPC 的维护流程**：
1. 在 `medical-ai-dubbo` 的 `com.medical.dubbo.api` 新增接口；模型放 `medical-ai-entity`（`Serializable` + 无参构造）；在 `DubboConstants` 登记版本/分组/超时。
2. provider 服务新增 `@DubboService(...)` 实现，放在该服务 `@EnableDubbo` 扫描包下（knowledge 为 `com.medical.dubbo.provider`）。
3. consumer 服务新增 `@DubboReference(...)` 注入（`check=false`）+ 降级逻辑。
4. 在 `DubboContractTest` 增加断言；单测、Docker 实机验收通过后同步 README 与本文档。

### 4.3 `KnowledgeCandidate` 从 record 改为可序列化 POJO

- 原因：Dubbo 默认 Hessian2 序列化要求 POJO 可序列化/可反射实例化，Java record 不适合作为跨进程传输模型。
- 改造：`implements Serializable`（`serialVersionUID = 1L`）+ 无参构造 + 全参构造；保留原 record 风格访问器（`chunkId()`、`documentId()`、`title()`、`content()`、`source()`、`publisher()`、`version()`、`sourcePage()`、`score()`、`withScore()`）→ 服务内与测试零改动；另加 JavaBean `getXxx()/setXxx()` → Jackson 输出 `/api/v1/ai/chat` 的 `references` 字段名与 record 时期一致（`chunkId`、`documentId`、…、`score`）。
- `DubboContractTest.knowledgeCandidateIsDubboSerializablePojo` 守护该约束。

### 4.4 双侧服务改造

| 位置 | 变更 |
|---|---|
| knowledge `dubbo/provider/KnowledgeRetrievalDubboServiceImpl` | 新增：`@DubboService(version/group/timeout=常量)`，构造器注入 `RagRetrievalService`；返回 `new ArrayList<>(...)`；`ping()` 返回应用名/版本 |
| knowledge `config/DubboProviderConfig` | 新增：条件化 `@EnableDubbo` 扫描 provider 包 |
| knowledge `controller/InternalRagController` | **删除**：不再暴露 `/internal/rag/retrieve` |
| knowledge `service/RagRetrievalService` | 仅更新 Javadoc（召回改由 Dubbo 暴露） |
| mini `client/DubboKnowledgeRetrievalClient` | 新增：`@DubboReference` 字段注入 + 降级；`@ConditionalOnProperty(medical.knowledge.client=dubbo, matchIfMissing=true)` |
| mini `config/DubboConsumerConfig` | 新增：条件化 `@EnableDubbo` 启用 `@DubboReference` 处理 |
| mini `client/HttpKnowledgeRetrievalClient` | **删除**：移除内部 HTTP 调用 |
| mini `client/KnowledgeRetrievalClient` / `StubKnowledgeRetrievalClient` | 仅更新 Javadoc（http→dubbo） |
| mini `config/QaProperties` / `RagPipeline` / `PromptTemplate` | 无改动（仍通过 `KnowledgeRetrievalClient` 抽象，默认实现切换为 Dubbo） |
| admin-service | 仅模块坐标与依赖调整，无代码逻辑变化（不引入 Dubbo） |

## 5. 配置变更

### 5.1 Nacos 配置（`D:\medical-qa\nacos-config\`）

`medical-qa-knowledge-service.yaml` 与 `medical-qa-mini-service.yaml` 新增 `dubbo:` 段（应用内 `application.yml` 同步保留本地兜底）：

```yaml
# knowledge-service（provider）
dubbo:
  enabled: ${DUBBO_ENABLED:true}
  application:
    name: medical-qa-knowledge-service
    qos-enable: false
  registry:
    address: nacos://${NACOS_SERVER_ADDR:127.0.0.1:8848}
    group: ${NACOS_GROUP:DEFAULT_GROUP}
    register-mode: interface
  protocol:
    name: dubbo
    port: ${DUBBO_PORT:20883}
    threads: 50
  provider:
    timeout: 10000

# mini-service（consumer）
dubbo:
  enabled: ${DUBBO_ENABLED:true}
  application:
    name: medical-qa-mini-service
    qos-enable: false
  registry:
    address: nacos://${NACOS_SERVER_ADDR:127.0.0.1:8848}
    group: ${NACOS_GROUP:DEFAULT_GROUP}
    register-mode: interface
  protocol:
    name: dubbo
    port: ${DUBBO_PORT:20882}
  consumer:
    check: false
    timeout: 10000
    retries: 0
```

- mini `medical.knowledge.client` 默认值由 `http` 改为 `dubbo`，删除 `medical.knowledge.service-url`。
- `nacos-init` 重新发布后回读校验：4/4 一致（knowledge 4391 字符、mini 3961 字符、admin 2498、gateway 4371）。

### 5.2 测试 profile

`medical-ai-mini-service` / `medical-ai-knowledge-service` 的 `src/test/resources/application-test.yml`：追加 `medical.dubbo.enabled: false` 与顶层 `dubbo.enabled: false`；mini 保持 `medical.knowledge.client: stub`。

## 6. Docker 与部署变更

- **jar 名变更**：`app\medical-ai-admin-service-1.0.0.jar`、`app\medical-ai-mini-service-1.0.0.jar`、`app\medical-ai-knowledge-service-1.0.0.jar`（compose build args `JAR_FILE` 同步更新；旧 `medical-qa-*-service-1.0.0.jar` 与 `medical-qa-server-1.0.0.jar` 均已移除）。
- **端口**：compose 三个服务分别 `expose 8081` / `8082 + 20882` / `8083 + 20883`；均不映射宿主机。知识库环境变量新增 `DUBBO_PORT=20883`，mini 新增 `DUBBO_PORT=20882`、`KNOWLEDGE_CLIENT=dubbo`（移除 `KNOWLEDGE_SERVICE_URL`）。
- **容器名/Nacos 服务名不变**，网关路由、`Docker启动.bat`/`Docker健康检查.bat`/`Docker状态.bat` 无需改名。
- `scripts/verify-deployment.js` 的关键文件清单更新为新 jar 名；`scripts/verify-gateway-auth.js` 断言文案更新为「Dubbo 召回」。
- 镜像体积：mini 68 MB→82 MB、knowledge 110 MB→124 MB（新增 Dubbo 3.3.8 + nacos-client-basic 等）。

## 7. 实机验证结果（2026-12-25 00:12–00:30）

| 项 | 结果 |
|---|---|
| 多模块单测 `mvn test` | **BUILD SUCCESS**：common 6 + entity 0（无测试）/ dubbo 3 + admin 10（4 跳过）+ mini 23 + knowledge 19 = **61 run / 0 fail / 4 skipped**（含新增 `DubboContractTest` 3、`DubboKnowledgeRetrievalClientTest` 3、`MedicalKnowledgeApplicationTests` provider 委托 1） |
| 打包 `mvn -DskipTests package` | 6 模块 SUCCESS；三个可执行 jar 正常 repackage |
| 依赖核查 | 三个服务 jar 内均仅 `dubbo-3.3.8` 系列 + `nacos-client-3.0.3`，`spring-core-6.2.11`（未被 Dubbo 降级） |
| Nacos 配置 | `nacos-init` 4/4 发布并回读一致（含新增 dubbo 段） |
| Dubbo 注册发现 | knowledge 日志：`REGISTER-SERVICE providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai`，实例 `172.18.0.9:20883`；mini 日志：`Available Invokers : 172.18.0.9:20883`，`Referred dubbo service: [com.medical.dubbo.api.KnowledgeRetrievalDubboService]` |
| `scripts/verify-gateway-auth.js` | **44 PASS / 0 FAIL**（2026-12-25 白名单收紧后扩项）；`/api/v1/ai/chat` 返回 `refs=3, provider=mock`（Dubbo 召回生效、`KnowledgeCandidate` 反序列化与 Jackson 输出正常）；方法级白名单、`/api/v1/system/info` 与 `/v3/api-docs` 仅 ADMIN、AI 非白名单接口兜底均通过 |
| `scripts/verify-deployment.js` | **38 PASS / 0 FAIL**（Docker 11 容器运行） |
| `scripts/verify-phase4.js` | **16 PASS / 0 FAIL** |
| `scripts/verify-minio.js` | **13 PASS / 0 FAIL** |
| `Docker健康检查.bat` | 11/11 容器 healthy；`/api/v1/system/health` → `application: medical-qa-admin-service, version 1.1.0, stage: phase-5-microservice, provider: mock`；7 个入口 HTTP 正常 |

> 说明：`verify-phase3.js` 仍为有状态脚本（固定样本 `phase3-knowledge.txt` 重复上传会报相同 SHA-256），与本次改造无关；MinIO/知识发布链路已由 `verify-minio.js` 13 项覆盖。

## 8. 维护手册

### 8.1 改代码后重新部署

```bat
cd /d D:\git\medical-qa\medical-ai
set JAVA_HOME=D:\medical-qa\bin\jdk-21
D:\medical-qa\bin\maven-3.9.9\bin\mvn -s D:\medical-qa\config\settings.xml -DskipTests package
copy medical-ai-knowledge-service\target\medical-ai-knowledge-service-1.0.0.jar D:\medical-qa\app\
copy medical-ai-mini-service\target\medical-ai-mini-service-1.0.0.jar D:\medical-qa\app\
copy medical-ai-admin-service\target\medical-ai-admin-service-1.0.0.jar D:\medical-qa\app\
cd /d D:\medical-qa\deploy\docker
docker compose up -d --build medical-qa-knowledge-service medical-qa-mini-service medical-qa-admin-service
```

修改了 Nacos 配置（`D:\medical-qa\nacos-config\*.yaml`）时，额外执行 `docker compose up -d nacos-init` 或启动 `Docker启动.bat` 重新发布。

### 8.2 跨模块调用排查

| 现象 | 排查步骤 |
|---|---|
| `/api/v1/ai/chat` 的 `references` 为空 | `docker logs medical-qa-mini-service \| findstr /i "Dubbo 召回"` 看是否降级；`docker logs medical-qa-knowledge-service \| findstr /i "REGISTER-SERVICE"` 看 provider 是否注册；在 Nacos 控制台服务列表搜索 `providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai` |
| provider 未启动 Dubbo | 检查 Nacos 配置 `dubbo.enabled` / `medical.dubbo.enabled` 未被设为 false；knowledge 启动日志应出现 `Dubbo Application[1.0](medical-qa-knowledge-service) is ready` |
| No provider available | 确认 knowledge 容器 healthy 且 `expose 20883`；确认 mini 与 knowledge 在同一 Docker 网络；`dubbo.consumer.check=false` 下首次调用失败不会导致启动失败，provider 恢复后自动发现 |
| 版本不匹配 | provider/consumer 的 `version`、`group` 必须等于 `DubboConstants.KNOWLEDGE_RETRIEVAL_VERSION`/`KNOWLEDGE_RETRIEVAL_GROUP`；修改接口后递增版本 |
| 单测卡住/端口占用 | 检查测试 yml 的 `dubbo.enabled=false` 与 `medical.dubbo.enabled=false` |

### 8.3 回退与止血

- 旧版 HTTP 架构的 `medical-qa-backend` 源码与 `medical-qa-backend/medical-qa-*-service-1.0.0.jar` 已在改造中清理；如需回退内部 HTTP 召回，请基于 `medical-ai` 源码恢复 `InternalRagController`、`HttpKnowledgeRetrievalClient`（并重建三个服务），同时回退 `docker-compose.yml` 与 Nacos 配置（去掉 `dubbo:` 段）。当前仅保留 Docker 微服务模式，旧单体 jar 与原生启动脚本（`一键启动.bat` 等）已移除。
- **临时止血**：若 Dubbo 注册中心异常导致问题，可在 Nacos 配置 / compose 环境设置 `DUBBO_ENABLED=false`，provider/consumer 均不启用 Dubbo；mini 的 `DubboKnowledgeRetrievalClient` 会因引用为空自动降级为空上下文（问答回复“资料不足”，不会返回 500），其余功能不受影响。

## 9. 变更文件清单（相对上一阶段）

- 新增目录/模块：`medical-ai/`（父 pom、README、`medical-ai-entity`、`medical-ai-dubbo`）→ 替换 `medical-qa-backend/`（旧目录已移除）；部署参考副本位于 `D:/medical-qa/medical-ai/`（已并入 gateway 与 embedding-service）。
- 模块重命名：`medical-qa-common`→`medical-ai-common`、`medical-qa-admin-service`→`medical-ai-admin-service`、`medical-qa-mini-service`→`medical-ai-mini-service`、`medical-qa-knowledge-service`→`medical-ai-knowledge-service`。
- 迁移：18 个实体/18 DTO/29 VO/1 `KnowledgeCandidate` 从各服务与 common 汇总到 `medical-ai-entity`（去重 `QaFeedback`、`QaFeedbackVO`）。
- 新增代码：`KnowledgeRetrievalDubboService`、`DubboConstants`、`DubboContractTest`、`KnowledgeRetrievalDubboServiceImpl`、`DubboProviderConfig`、`DubboKnowledgeRetrievalClient`、`DubboConsumerConfig`、`DubboKnowledgeRetrievalClientTest`。
- 删除代码：`InternalRagController`、`HttpKnowledgeRetrievalClient`。
- 修改配置：三个服务 `application.yml`、mini/knowledge `application-test.yml`、`nacos-config/medical-qa-knowledge-service.yaml`、`nacos-config/medical-qa-mini-service.yaml`、`deploy/docker/docker-compose.yml`、`scripts/verify-deployment.js`、`scripts/verify-gateway-auth.js`。
- 文档：`medical-ai/README.md`（新建）、`docs/medical-ai-modules-dubbo.md`（本文）、根 `README.md`、`deploy/docker/README.md`、`docs/backend-service-split.md` 顶部阅读提示、开发仓库 `README.md` 最新架构段。
