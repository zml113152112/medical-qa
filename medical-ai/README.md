# medical-ai · 后端多模块工程

> 医疗健康知识问答系统后端（JDK 21 / Spring Boot 3.5.6 / Spring Cloud 2025.0.0 / Spring Cloud Alibaba 2025.0.0.0 / Apache Dubbo 3.3.8 / MyBatis-Plus 3.5.12）
>
> **IDEA 使用方式**：`File → Open` 选择本目录 `D:\git\medical-qa\medical-ai`（打开根 `pom.xml` 即可），IDEA 会自动识别为 Maven 多模块工程，各模块出现在 Project 树与 Maven 面板中。

## 一、模块布局（标准 IDEA Maven 多模块）

```
medical-ai/                              ← 父工程（packaging=pom，统一管理依赖版本）
├── pom.xml
├── medical-ai-common/                   公共基础（jar）
├── medical-ai-entity/                   数据模型（jar）：entity / dto / vo / KnowledgeCandidate
├── medical-ai-dubbo/                    Dubbo 契约与维护（jar）：RPC 接口 + 常量 + 契约测试
├── medical-ai-admin-service/            管理后台服务（可执行 jar，8081）
├── medical-ai-mini-service/             小程序服务（可执行 jar，8082，Dubbo 消费方）
├── medical-ai-knowledge-service/        知识库服务（可执行 jar，8083，Dubbo 提供方）
└── medical-qa-gateway/                  统一网关（可执行 jar，8088，WebFlux 响应式）
```

每个模块均为标准 `src/main/java`、`src/main/resources`、`src/test/java`、`src/test/resources` 布局，包名统一 `com.medical.*`。

| 模块 | 依赖 | 职责 | 运行端口 |
|---|---|---|---|
| `medical-ai-common` | Spring Web / Validation / Redis / MyBatis-Plus / springdoc | `Result`/`ResultCode`/`PageResult`/`BusinessException`/`GlobalExceptionHandler`、`AuthInterceptor` + `TokenResolver` SPI + `RedisTokenResolver`、`MedicalSafetyGuard`、`KnowledgeProperties`/`QaProperties`/`SecurityProperties`、`WebMvcConfig`/`OpenApiConfig`/`MybatisPlusConfig`、`JsonbStringTypeHandler`/`VectorStringTypeHandler`、工具类 | — |
| `medical-ai-entity` | common、mybatis-plus-annotation、jakarta.validation | 全部 `@TableName` 实体（17 个：知识库 12 + 管理端 3 + 问答 4，其中 `QaFeedback` 管理端/小程序共用一份）、DTO（18）、VO（28）、`KnowledgeCandidate`（跨服务召回模型）；所有包名与原服务一致（`com.medical.entity` / `com.medical.dto` / `com.medical.vo` / `com.medical.ai`），供各服务直接依赖调用 | — |
| `medical-ai-dubbo` | entity | **Dubbo 维护模块**：`com.medical.dubbo.api.KnowledgeRetrievalDubboService`（`retrieve(question, topK)` + `ping()`）、`com.medical.dubbo.constant.DubboConstants`（接口版本 `1.0.0`、分组 `medical-ai`、超时 `10000ms`、重试 `0`、端口 `20883/20882`）、`DubboContractTest` 契约守护测试。新增跨模块 RPC 时，接口与常量都放这里 | — |
| `medical-ai-admin-service` | common、entity | 登录/登出/当前用户、用户角色初始化、系统健康与信息、管理端反馈审核（`GET /api/v1/ai/feedback/list`，仅 ADMIN）。不参与 Dubbo 调用（令牌校验共享 Redis） | 8081（仅容器内） |
| `medical-ai-mini-service` | common、entity、dubbo、Dubbo starter | AI 问答 `/api/v1/ai/chat`、会话历史、反馈提交、Prompt/LLM/安全审核；`DubboKnowledgeRetrievalClient` 通过 `@DubboReference` 调用知识库召回，超时/异常降级为空上下文 | 8082 + Dubbo 20882（仅容器内） |
| `medical-ai-knowledge-service` | common、entity、dubbo、Dubbo starter、PDFBox/POI/jsoup/MinIO | 知识库全部域能力（分类/标签/文档/版本/审核/切片/解析任务/向量化/Embedding/混合检索/看板）；`KnowledgeRetrievalDubboServiceImpl`（`@DubboService`）暴露 `KnowledgeRetrievalDubboService`；不再提供 `/internal/**` HTTP 接口 | 8083 + Dubbo 20883（仅容器内） |
| `medical-qa-gateway` | Spring Cloud Gateway WebFlux / Nacos Discovery & Config / LoadBalancer / Resilience4j / Redis Reactive | 统一网关：登录令牌校验、角色权限规则、跨域、路由与熔断降级；路由/白名单/权限规则托管在 Nacos `medical-qa-gateway.yaml` | 8088（仅容器内） |

> **运行服务名保持不变**：`spring.application.name`、Nacos 配置 dataId（`medical-qa-*.yaml`）、网关 `lb://medical-qa-*-service`、容器名/服务名仍为 `medical-qa-*-service`，只是 Maven 模块与 jar 名改为 `medical-ai-*`（`medical-ai-*-service-1.0.0.jar`），以免影响已有的网关路由与注册发现。

## 二、跨模块调用（Apache Dubbo 3.3.8 + Nacos 3.0.3 注册中心）

```text
mini-service (8082)                                  knowledge-service (8083)
  RagPipeline                                          RagRetrievalService（检索 + 重排）
    └─ KnowledgeRetrievalClient                          ▲
         └─ DubboKnowledgeRetrievalClient                │
              @DubboReference(version=1.0.0,             │ implements
                group=medical-ai, timeout=10000,     KnowledgeRetrievalDubboService
                retries=0, check=false)                  │
                      │  dubbo://<knowledge-ip>:20883     │
                      └──────────── RPC ──────────────► @DubboService
                                                        KnowledgeRetrievalDubboServiceImpl
                                                        （注册到 Nacos：providers:com.medical.dubbo.api.
                                                          KnowledgeRetrievalDubboService:1.0.0:medical-ai）
```

- **接口契约**（`medical-ai-dubbo`）：
  - `List<KnowledgeCandidate> retrieve(String question, int topK)`——已脱敏问题，返回重排后的知识片段（空问题返回空列表，`topK<=0` 默认 3，最大 10）。
  - `String ping()`——维护探活，返回 `medical-qa-knowledge-service/dubbo/1.0.0`。
  - `KnowledgeCandidate` 位于 `medical-ai-entity`，实现 `Serializable`（`serialVersionUID=1L`）、保留无参构造器与 record 风格访问器（`chunkId()` 等，兼容原调用），同时提供 JavaBean getter 供 Jackson 输出 `/api/v1/ai/chat` 的 `references`。
- **序列化与协议**：`dubbo` 协议 + Hessian2；返回 `ArrayList` 可序列化集合。
- **注册中心**：`dubbo.registry.address: nacos://${NACOS_SERVER_ADDR:...}:8848`，`register-mode: interface`；依赖 `dubbo-nacos-spring-boot-starter` 并**排除其自带的 nacos-client 2.5.2**，统一使用 Spring Cloud Alibaba 的 nacos-client 3.0.3（与 Nacos 3.0.3 服务端匹配）。
- **治理**：provider `timeout=10000`；consumer `timeout=10000 / retries=0 / check=false`；消费端任何异常（超时、无提供者、序列化失败）都只记 WARN 并返回空列表，问答仍正常回复“资料不足”。
- **启动装配**：应用启动类**不**标注 `@EnableDubbo`；knowledge 用 `DubboProviderConfig`（`@EnableDubbo(scanBasePackages="com.medical.dubbo.provider")`）、mini 用 `DubboConsumerConfig`（`@EnableDubbo`），两者均带 `@ConditionalOnProperty(name="medical.dubbo.enabled", havingValue="true", matchIfMissing=true)`。测试 profile 设置 `medical.dubbo.enabled=false` + `dubbo.enabled=false`，不连注册中心、不监听 RPC 端口，mini 测试使用 `medical.knowledge.client=stub`。
- **Nacos 配置**（`D:\medical-qa\nacos-config\medical-qa-knowledge-service.yaml` / `medical-qa-mini-service.yaml`）中维护 `dubbo:` 段，应用内 `application.yml` 保留同结构本地兜底。

### 新增一个跨模块 Dubbo 服务（维护流程）

1. 在 `medical-ai-dubbo` 的 `com.medical.dubbo.api` 下新增接口，入参/出参类型放 `medical-ai-entity`（需 `Serializable` + 无参构造）；在 `DubboConstants` 中登记版本、分组、超时（不兼容变更必须递增 version）。
2. provider 服务中新增 `@DubboService(version/group/timeout 取自 DubboConstants)` 实现类，放到该服务的 `DubboProviderConfig` 扫描包下（knowledge 为 `com.medical.dubbo.provider`）。
3. consumer 服务中通过 `@DubboReference(version/group 同常量, timeout, retries=0, check=false)` 字段注入，并加 `@ConditionalOnProperty` 开关与降级逻辑。
4. 在 `DubboContractTest` 补充接口/模型/版本断言；单测与 Docker 实机验收通过后更新本文档与 `D:\medical-qa\docs\`。

## 三、构建与测试

环境：`JAVA_HOME=D:\medical-qa\bin\jdk-21`，Maven 3.9.9，`-s D:\medical-qa\config\settings.xml`（阿里云镜像）。

```bash
cd D:\git\medical-qa\medical-ai

# 全模块单元测试（61 项：common 6 / dubbo 3 / admin 10(4 项集成默认跳过) / mini 23 / knowledge 19）
mvn -s D:\medical-qa\config\settings.xml test

# 打包（生成四个可执行 boot jar）
mvn -s D:\medical-qa\config\settings.xml -DskipTests package
# 产物：
#   medical-ai-admin-service/target/medical-ai-admin-service-1.0.0.jar
#   medical-ai-mini-service/target/medical-ai-mini-service-1.0.0.jar
#   medical-ai-knowledge-service/target/medical-ai-knowledge-service-1.0.0.jar
#   medical-qa-gateway/target/medical-qa-gateway-1.0.0.jar
```

部署到 Docker 时，把上述三个 jar 复制到 `D:\medical-qa\app\`，再执行 `docker compose up -d --build medical-ai-...`（compose 中 `JAR_FILE` 参数即对应这三个文件名）；Nacos 配置改动后执行 `docker compose up -d`（会重新运行 `nacos-init` 发布 4 份配置）。

## 四、常见问题

| 现象 | 排查 |
|---|---|
| mini 问答 `references` 为空且日志 `Dubbo 调用知识库服务召回失败` | 看 `docker logs medical-qa-mini-service` 与 `docker logs medical-qa-knowledge-service`；确认 Nacos 服务列表中 `providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai` 有健康实例、容器 20883 端口可达 |
| provider 未注册 | 检查 `medical.dubbo.enabled` / `dubbo.enabled` 是否被配置成 false；检查 knowledge 日志中 Dubbo 启动与 export 信息 |
| 注册中心连接失败 | 确认 `dubbo.registry.address` 使用 `nacos://nacos:8848`（容器内），且 nacos-client 版本为 3.0.3（`mvn dependency:tree -Dincludes=com.alibaba.nacos:nacos-client`） |
| 单测启动变慢或端口冲突 | 确认测试 `application-test.yml` 中 `dubbo.enabled=false` 与 `medical.dubbo.enabled=false` 均存在 |
