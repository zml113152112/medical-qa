# 后端 Service 接口化 / Mapper XML / 事务改造说明与遗留问题记录

> 记录时间：2026-12-26 ~ 2026-12-27
> 范围：`D:\medical-qa\medical-ai`（admin / mini / knowledge 三个业务服务 + common / entity / dubbo）

---

## 一、本次改造已完成内容

### 1. Service 接口 + 实现类（`@Service`）

所有业务 Service 拆分为接口（原包 `com.medical.service` / `com.medical.knowledge` / `com.medical.collector` / `com.medical.rag.es`）+ 实现类（`*.impl.*ServiceImpl`，`@Service` + `implements`），控制器与其它 Service 一律依赖接口：

- **admin-service**：`AdminFeedbackService`、`AuthService`（`extends TokenResolver`）、`MiniUserAdminService`、`RbacAdminService`、`SystemService`、`TokenUsageService`
- **mini-service**：`MiniAuthService`、`MiniAvatarStore`、`MiniTokenService`、`WeChatAccessTokenService`、`QaFeedbackService`（`QaService` 原已接口化）
- **knowledge-service**：`AuditService`、`CategoryService`、`ChunkService`、`DashboardService`、`DocumentService`、`ParseTaskService`、`PublicKnowledgeService`、`RagRetrievalService`、`TagService`、`DocumentParseService`、`KnowledgeFileService`、`VectorizationService`、`CollectorService`、`CollectorIngestService`、`EsIndexService`、`EsSyncService`

保留为具体类（非业务 Service，属策略/技术组件，已由既有接口抽象）：
`DbQaSessionStore` / `InMemoryQaSessionStore`（`QaSessionStore` 策略实现，`@Repository`）、`CategoryNameCache`、`PromptTemplate`、`RagPipeline`、`HybridSearchService`、`EsHybridSearchService`（`HybridSearchEngine`）、`MockKnowledgeRetriever` / `PgVectorKnowledgeRetriever` / `EsKnowledgeRetriever`（`KnowledgeRetriever`）、`QueryVectorCache`、`RecallResultCache` 等。

嵌套 `record`/枚举随接口上移：`MiniTokenService.TokenPayload`、`DocumentParseService.ChunkParams`、`KnowledgeFileService.StoredFile`、`EsIndexService.CompensateResult`、`CollectorIngestService.Outcome`、`WeChatAccessTokenService.CachedToken`、`MiniAvatarStore.StoredAvatar`。

### 2. PostgreSQL 复杂查询迁入 `mapper.xml`

新增/完善的 Mapper XML（`classpath*:/mapper/**/*.xml`，`map-underscore-to-camel-case: true`）：

| 模块 | XML | 承载语句 |
| --- | --- | --- |
| knowledge | `mapper/RagEligibleChunkMapper.xml` | `selectEligibleByKeyword`、`countPublicSearch`、`searchPublicPage`（`LEFT(content,200)` + `LIMIT/OFFSET`）、`selectEligibleByIds`（`foreach IN`） |
| knowledge | `mapper/RagSearchMapper.xml` | `lexicalSearch`（`similarity()` / `GREATEST`）、`vectorSearch`（`<=>` + `VectorStringTypeHandler::vector()`） |
| knowledge | `mapper/VectorizationMapper.xml` | `selectPending`、`selectAllEnabled`、`updateEmbedding`、`selectEmbeddingColumnType`、`markFailed`、`stats` |
| knowledge | `mapper/EsSyncMapper.xml` | `selectEligibleByDocument`、`selectAllEligible`、`selectEligibleHashes`（`to_char(...,'YYYY-MM-DD')`）、`<sql id="chunkColumns">` |
| knowledge | `mapper/MedicalDocumentMapper.xml` | `countByCategory`（`GROUP BY category_id` + 可选 `publicOnly` 过滤）、`dashboardStats`（单次聚合 `COUNT(*) FILTER (WHERE ...)`） |
| admin | `mapper/SysUserMapper.xml` | `countUsersByRole`（`GROUP BY role_id`） |
| admin | `mapper/QaFeedbackMapper.xml` | `selectRecent`（`ORDER BY create_time DESC LIMIT`） |
| admin | `mapper/QaMessageMapper.xml` | `selectUsageRows`（`WHERE role IN (...) AND create_time >= ?`） |
| mini | `mapper/QaSessionMapper.xml` | `selectActiveSessions`（`status='ACTIVE' ... LIMIT`） |
| mini | `mapper/QaMessageMapper.xml` | `selectRecentMessages`（`ORDER BY create_time DESC, id DESC LIMIT`） |

原 mapper 接口上的 `@Select`/`@Update` 注解 SQL 已移除，改为纯接口方法 + XML；其余简单单表/主键操作使用 MyBatis-Plus `BaseMapper`、`LambdaQueryWrapper`、`Page` 分页与雪花 ID。

### 3. Controller 统一 `@Controller` + `@ResponseBody`

23 个 `@RestController` 改为 `@Controller` + 类级 `@ResponseBody`（admin 8 个、knowledge 12 个、mini 3 个）；`GlobalExceptionHandler` 保持 `@RestControllerAdvice`。

### 4. 事务补齐（`@Transactional(rollbackFor = Exception.class)`）

- admin：`AuthServiceImpl.login`、`MiniUserAdminServiceImpl.updateStatus/delete`，以及原有 `RbacAdminServiceImpl` 9 处。
- mini：`MiniAuthServiceImpl.login/updateProfile/uploadAvatar/bindPhone`、`QaFeedbackServiceImpl.submit`、`QaServiceImpl.chat/deleteSession`、`DbQaSessionStore.createOrGet/delete/appendWithUsage/updateTokenUsage`。
- knowledge：`AuditServiceImpl.record`、`DocumentParseServiceImpl.execute/rebuildChunks`、`ParseTaskServiceImpl.retry`（改为 `TransactionSynchronizationManager` afterCommit 触发异步解析），以及原有 `CategoryServiceImpl`、`ChunkServiceImpl`、`DocumentServiceImpl`（10 处）、`TagServiceImpl`、`CollectorIngestServiceImpl.ingest`。
- 编排/外部系统类方法**有意不加单事务**：`CollectorServiceImpl.run`（多源采集编排）、`VectorizationServiceImpl.backfill`（逐条部分容忍，靠 `running` 原子锁）、`EsIndexService`/`EsSyncService`（ES 外部调用不可回滚）。

### 5. 垃圾代码清理

- 抽取 `TextCleaner.clean`、`HashUtil.sha256` 到 `medical-ai-common`，删除各 Service 内重复实现与静态方法。
- 删除死代码：`MiniAvatarStore.isManagedUrl`（接口 + 实现）、`MiniAuthServiceImpl.trimToNull`（合并到 `blankToNull`）。
- 清理服务接口/实现/控制器中脚本迁移留下的通配 import（`import com.medical.service.*` 等）与未使用 import。

---

## 二、遗留问题记录（"其他的问题"）

> 严重度：P0 上线阻塞 / P1 建议尽快 / P2 优化项

| # | 级别 | 问题 | 说明与建议 |
| --- | --- | --- | --- |
| 1 | P1 | **同类内部调用绕过 Spring 代理** | `VectorizationServiceImpl.reindex` 内部调用 `backfill`（后者非事务、靠 `running` 锁）；`DocumentParseServiceImpl.execute` 自调用 `rebuildChunks`，导致 `rebuildChunks` 上的 `@Transactional` 不生效；`QaServiceImpl.chat` 内部调用自身方法同样风险。建议拆分 Bean 或注入自身代理 / `TransactionTemplate`。 |
| 2 | P1 | **审计记录与业务事务同生共死** | `AuditServiceImpl.record` 带 `@Transactional` 且 try/catch 吞异常：在业务事务（如 `DocumentServiceImpl.review`）内调用时，若主事务回滚，审计记录一起回滚；若希望"操作失败也留痕"应改为 `REQUIRES_NEW` 或 `TransactionTemplate(PROPAGATION_REQUIRES_NEW)`。 |
| 3 | P1 | **非单事务编排的边界文档化** | 采集（`CollectorServiceImpl.run`）、向量化回填（`VectorizationServiceImpl.backfill`）、ES 索引/同步（`EsIndexServiceImpl` / `EsSyncServiceImpl`）涉及 HTTP/ES/pgvector 外部副作用，不可回滚，现依赖 `running` 原子标记 + 失败计数 + 定时补偿。需确认监控告警与重试策略，避免长期 `running` 卡死。 |
| 4 | P1 | **单元测试覆盖薄弱** | 绝大多数 Controller / Service 无单测；admin 15 个测试中 4 个 skipped（依赖真实 DB/Redis 的集成测试）。新增 XML 查询与事务行为无回归保护，建议补 `@MybatisTest`（或 Testcontainers PG）用例。 |
| 5 | P1 | **Mapper XML 的 PostgreSQL 方言依赖** | XML 中使用了 `FILTER (WHERE ...)`、`LEFT(content,200)`、`::vector`、`<=>`、`similarity()`、`to_char()`、`ILIKE`、`format_type`、`pg_attribute` 等 PG 特性，H2 测试 profile 无法执行，仅在真实 PG 冒烟时验证。另：`RagEligibleChunkMapper.countPublicSearch/searchPublicPage` 的 `#{keyword}` 不能为 null（依赖调用方保证）；`RagSearchMapper` 依赖 `pg_trgm` 扩展。 |
| 6 | P1 | **认证路径规则双处硬编码** | `AuthInterceptor`（common）对 `/api/v1/admin`、`/api/v1/ai/feedback/list` 等路径规则硬编码，与网关 `permit-rules` 两份维护，容易漂移；建议统一配置源或由网关下发。 |
| 7 | P1 | **生产 Redis `KEYS` 命令** | `AuthServiceImpl` 使用 `redis.keys(TOKEN_KEY_PREFIX + "*")`（吊销用户令牌等场景），大数据量下阻塞 Redis；建议改用 `SCAN` 或按 userId 维护 token 索引集合。 |
| 8 | P1 | **Gitea 源仓库 `D:\git\medical-qa` 滞后** | 该仓库缺少 RBAC、Lombok 精简、小程序用户管理、本次接口化/XML/事务改造。若 Jenkins 从 Gitea 拉取构建并部署，会回退线上源码，部署前必须先同步提交。 |
| 9 | P0 | **微信凭据与 dev 登录开关** | `deploy/docker/.env` 中 `WECHAT_APPID` / `WECHAT_APP_SECRET` 为空、`WECHAT_DEV_LOGIN=true`（dev 伪 openid 登录），上线前必须配置真实凭据并关闭 dev 登录；小程序 request 合法域名需加入网关 `:8088`。 |
| 10 | P2 | **mini-service 的 `TokenResolverConfig` 冗余** | `TokenResolverConfig` 提供的 `RedisTokenResolver` 目前仅为满足 `AuthInterceptor` 注入，C 端令牌实际由 `MiniAuthServiceImpl.requireUser` + `MiniTokenService` 校验，注释也写明"保留解析能力"。建议评估后删除或明确用途。 |
| 11 | P2 | **重复/重叠的查询职责** | `MedicalChunkMapper.xml#selectEligibleByKeyword` 与 `RagEligibleChunkMapper.xml#selectEligibleByKeyword` 语义部分重叠，建议收敛为一个。 |
| 12 | P2 | **VO 组装重复代码** | 各 Service 内重复的 `DateTimeFormatter` 常量、`format(LocalDateTime)`、`String.valueOf(id)`、`toVO` 私有方法可抽公共工具/Mapper；`AuditService`、`DashboardService`、`RagRetrievalService` 接口暴露了 `toVO` 等内部方法，建议收敛。 |
| 13 | P2 | **Long 主键与 JS 精度** | 雪花 ID 超出 JS 安全整数范围：VO 已序列化为 String 缓解，但路径参数 / 请求体中的 `Long id`、`messageId` 仍为数字，前端需注意；建议统一字符串传参。 |
| 14 | P2 | **`InMemoryQaSessionStore.list()` 无上限** | 内存在线会话全量取回并排序；`DbQaSessionStore` 已有 `MAX_SESSIONS=200` 上限。建议保持一致。 |
| 15 | P2 | **`AuthServiceImpl` / `MiniAuthServiceImpl` 等方法内异常风格不统一** | 部分 Controller 直接 `return Result.fail(ResultCode.XXX)`（如 `AiChatController.deleteSession`），部分抛 `BusinessException` 交给全局处理器；建议统一为抛出业务异常。 |
| 16 | P2 | **权限依赖拦截器而非方法级安全** | `@RequireRole("ADMIN")` 由拦截器校验，未启用 Spring Security 方法级注解，内部调用或新增路由漏配即失守；新增接口务必确认路径覆盖。 |
| 17 | P2 | **H2 与 PG 行为差异影响测试可信度** | `Phase*ContractTest`、`KnowledgeTableMappingTest` 等基于 H2，无法覆盖 PG 方言函数与数组/向量类型，需以真实 PG 冒烟结果为准。 |

---

## 三、上线前检查清单

- [ ] `deploy/docker/.env`：配置 `WECHAT_APPID` / `WECHAT_APP_SECRET`，将 `WECHAT_DEV_LOGIN` 置为 `false`
- [ ] 同步 `D:\medical-qa` 最新代码到 `D:\git\medical-qa`（Gitea）
- [ ] 重新打包并重建 `medical-qa-admin-service`、`medical-qa-mini-service`、`medical-qa-knowledge-service` 容器
- [ ] 经网关 `:8088` 冒烟：管理端登录/用户/角色、AI 反馈列表、Token 用量、知识库看板、分类树、公开检索、向量化状态、ES 同步状态、RAG 检索、小程序登录/个人资料/历史会话
- [ ] 核对 MySQL/PostgreSQL 迁移脚本（含 `V6__mini_user.sql`）已挂载执行
