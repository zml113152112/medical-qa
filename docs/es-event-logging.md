# 搜索事件与平台操作日志 ES 落库方案（已落地）

> 落地时间：2026-12-28 · 环境：`D:\medical-qa` Docker 全栈（ES 8.17.0）

## 1. 设计原则

- 用户搜索事件与平台端操作日志**全部写入 ES 独立索引，不再写入 PostgreSQL**；
- ES 无「数据库」概念，以独立索引前缀 + 独立索引模板 + 独立读写别名实现隔离，与知识切片 `medical_chunk_v*` / `medical_chunk_read` 白名单完全分开，不参与 RAG 与 C 端公开检索；
- 按月索引 + 每日 04:10 定时清理 180 天前旧索引（写别名当前指向索引永不删除）；
- 异步有界队列 + 批量 `_bulk` 写入，ES 异常只降级告警，不阻断搜索或后台写操作；
- 搜索关键词与操作 detail 统一过 `SensitiveInfoMasker`，用户与 IP 只保存不可逆短哈希，不存 openid / 令牌 / 明文 IP。

## 2. 索引与模板

| 模板 | `index_patterns` | 写别名 / 读别名 | 说明 |
|---|---|---|---|
| `medical_search_events_template` | `medical_search_event-*` | `medical_search_event_write` / `medical_search_event_read` | C/H5/小程序搜索事件（含零命中/低命中） |
| `medical_audit_events_template` | `medical_audit_event-*` | `medical_audit_event_write` / `medical_audit_event_read` | 平台操作日志 |

- 模板文件：`scripts/es/medical_search_events_template.json`、`scripts/es/medical_audit_events_template.json`（`priority=210`、`dynamic=strict`、1 shard / 0 replica、`refresh_interval=5s`）；
- 初始化脚本：`node scripts/es/init-event-templates.js`（幂等创建模板、别名与当月索引；`--cleanup` 可手动触发过期索引清理）；
- 应用侧 `EsEventClient.ensureWriteIndex` 在写别名缺失时兜底建当月索引；`EventIndexCleanupScheduler` 每日 04:10 清理过期月份。
- 配置项 `medical.event-index.*`：`enabled`、`queue-capacity=2000`、`batch-size=100`、`flush-interval-ms=1000`、`retention-days=180`、`cleanup-cron`、`suggestion-dir`、`EVENT_SUGGESTION_DIR` 等环境变量可覆盖。

## 3. 埋点与写入链路

| 数据流 | 代码位置 | 关键字段 |
|---|---|---|
| 搜索事件 | `PublicKnowledgeServiceImpl.search()`（finally 埋点，前端零改动） | `keyword`、`keyword_clean`、`category_type`、`page_num/page_size`、`hit_count`、`returned_count`、`zero_hit`、`low_hit`（≤2）、`source`、`user_key`、`client_ip_hash`、`latency_ms`、`trace_id`、`@timestamp` |
| 操作日志 | `AuditServiceImpl.record()`（改道 ES，不再写 `sys_audit_log`） | `operator`、`operation`、`target_type/target_id`、`detail_masked`、`service`、`role_code`、`http_method`、`request_path`、`result`、`duration_ms`、`ip`、`trace_id`、`@timestamp` |

`EsEventClient` 位于 `com.medical.rag.es`，基于既有 Spring `RestClient`（无新增 Maven 依赖），有界队列满时丢弃并限频告警。

## 4. 后台接口与页面

| 接口 | 权限 | 说明 |
|---|---|---|
| `GET /api/v1/knowledge/analytics/search-gaps?days=&minCount=&size=` | ADMIN | 聚合近 N 天零命中与低命中词（次数、首末时间、来源分布），给后台提供采集方向 |
| `POST /api/v1/knowledge/analytics/search-gap/draft` | ADMIN | body `{keyword, categoryType}`，生成采集建议草稿到 `data/collector/suggestions/`，状态 `DRAFT_PENDING_REVIEW` |
| `GET /api/v1/knowledge/audit/event-page?pageNum=&pageSize=&keyword=&operation=&operator=&result=&days=` | ADMIN | ES 平台操作日志分页查询 |

管理端：新增菜单「搜索空白与采集建议」（`SearchGapView.vue`），「操作日志」（`AuditLogView.vue`）支持「ES 操作日志（新）/ PG 历史归档（只读）」切换。

**采集边界**：草稿只生成在 `suggestions` 目录，需人工补全权威资料后移入 `data/collector/inbox` 并走既有审核与 ADMIN 发布流程，**不会自动采集或发布**。

## 5. 历史迁移与验收

- 迁移脚本 `node scripts/es/migrate-audit-to-es.js`：只读 PG `sys_audit_log`，按固定 `_id=pg-audit-<id>` 幂等写入 `medical_audit_event_write`（本次迁移 1697 条；PG 原表保留为只读归档，不再新增）。
- 线上验收 `node scripts/verify-event-logging.js`：**21 PASS / 0 FAIL**（模板与别名隔离、零命中/有命中/脱敏、search-gaps 聚合、草稿生成、操作日志切 ES 且 PG 零新增、新页面资源）。
- 全量单测 **200/200 通过（4 skipped）**；部署回归 36 PASS / 2 FAIL（既有 381 篇待审 + AI_API_KEY 未配，无新增回归）；`medical_chunk_v1` 仍 139 条未受影响。
- Kibana 中可新建 Data View `medical_search_event_read` 与 `medical_audit_event_read` 查看事件趋势与操作日志。
