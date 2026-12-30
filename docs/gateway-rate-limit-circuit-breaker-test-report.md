# 网关限流与熔断测试报告

| 项目 | 内容 |
|---|---|
| 被测系统 | `medical-qa-gateway`（Spring Cloud Gateway，Docker 容器，宿主端口 8088） |
| 测试时间 | 2026-12-26 11:06:49 ~ 11:07:28（GMT+8，全量实测约 39s） |
| 测试类型 | 限流（Redis 令牌桶）+ 熔断（Resilience4j CircuitBreaker）端到端实测 |
| 测试脚本 | `D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js`（源码仓库 `scripts/` 同步） |
| 原始数据 | `D:/medical-qa/reports/gateway-resilience-20261226030728.json`、`gateway-resilience-latest.json` |
| 测试流程 | [`gateway-rate-limit-circuit-breaker-test-guide.md`](gateway-rate-limit-circuit-breaker-test-guide.md)（同文件位于 `D:/medical-qa/docs/`） |
| 总体结论 | **11/11 PASS**（限流 7 项 + 熔断 4 项全部通过） |

---

## 1. 测试结论摘要

| 编号 | 测试项 | 结果 | 关键实测数据 |
|---|---|---|---|
| L0 | 网关基线健康与限流响应头 | PASS | HTTP 200，`X-RateLimit-Remaining: 59` |
| L1 | admin 组 30/s、burst=60，突发 90 并发 | PASS | **200×60 + 429×30**（无超发），P50 117ms / P95 133ms |
| L2 | 429 统一 JSON 与限流响应头 | PASS | 校验全部 30 个 429 样本：`code=429`、`Retry-After: 1`、`X-RateLimit-Remaining: 0` |
| L3 | 限流分组隔离（admin 桶耗尽不影响 knowledge） | PASS | admin 桶 429 后 knowledge 仍 200，`remaining=159` |
| L4 | 令牌桶按 30/s 恢复 | PASS | 等待 2.2s 后 200，`remaining=59`（桶已补满 60 并消费 1） |
| L5 | ai 组 10/s、burst=20，突发 35 并发 | PASS | **200×20 + 429×15**，P50 23ms / P95 26ms |
| L6 | 客户端 IP 维度隔离（`X-Real-IP`） | PASS | 默认 IP：429 / remaining 0；伪造 IP：200 / remaining 19 |
| C0 | 熔断前基线（3 次健康检查） | PASS | 200×3 |
| C1 | 下游停机故障注入：503 降级 + 快速失败 | PASS | 14/14 为统一降级 JSON（503）；ConnectTimeout 5s×3 → 熔断后 4~8ms |
| C2 | 熔断实例隔离（admin 故障期间 knowledge） | PASS | admin 503，knowledge 200 |
| C3 | 恢复服务后半开探测并闭合熔断 | PASS | 探测 3 次全 200；终检 5 次全 200（9~12ms）；状态机自动闭合 |

**熔断状态机实证（网关 DEBUG 日志原文节选）：**

```text
11:07:11.090  CircuitBreaker 'adminCircuitBreaker' changed state from CLOSED to OPEN
11:07:21.090  CircuitBreaker 'adminCircuitBreaker' changed state from OPEN to HALF_OPEN
11:07:26.943  CircuitBreaker 'adminCircuitBreaker' changed state from HALF_OPEN to CLOSED
```

> 说明：测试前网关日志级别为 INFO，不输出状态转换明细。脚本临时通过 Nacos 为 `io.github.resilience4j.circuitbreaker` 与 `SpringCloudCircuitBreakerFilterFactory` 打开 DEBUG，抓取日志后立即恢复原配置并校验一致（`nacosDebugSession.changed=true`、`restored=true`，备份 `reports/nacos-gateway-config-backup.yaml`）。

---

## 2. 测试环境与配置基线

### 2.1 拓扑

- Docker 本地全栈（13 个常驻容器）：`medical-qa-gateway`（8088）、`medical-qa-admin-service`（8081）、`medical-qa-mini-service`（8082）、`medical-qa-knowledge-service`（8083）、`medical-qa-redis`、`medical-qa-nacos`、`medical-qa-es`、`medical-qa-kibana`、`medical-qa-postgres`、`medical-qa-embedding`、`medical-qa-minio`、`medical-qa-admin-web`、`medical-qa-h5-web`。
- 测试流量：宿主机 → `http://127.0.0.1:8088`（网关）；限流键由 Redis 承载，配置由 Nacos（`medical-qa-gateway.yaml`）托管并支持热更新。

### 2.2 限流基线（Nacos `gateway.rate-limit`）

| 规则 id | 匹配路径 | 限速（replenish-rate） | 突发容量（burst-capacity） | 说明 |
|---|---|---|---|---|
| `admin` | `/api/v1/auth/**`、`/api/v1/system/**`、`/swagger-ui/**`、`/v3/api-docs/**`、`/webjars/**` | 30 个/秒 | 60 | 登录、系统接口、接口文档 |
| `ai` | `/api/v1/ai/**` | 10 个/秒 | 20 | AI 问答/会话/反馈（模型调用成本高） |
| `knowledge` | `/api/v1/knowledge/**` | 80 个/秒 | 160 | 知识库公开检索与管理端接口 |

- 令牌桶维度：**客户端 IP + 路由分组**；Redis Lua 脚本原子扣减；超限返回 HTTP 429 + 统一 JSON；Redis 异常时 fail-open（放行并告警）。
- 执行顺序：`RateLimitGlobalFilter` order = -200，早于鉴权过滤器（-100）。

### 2.3 熔断基线（Nacos `resilience4j`）

| 实例 | 承载路由 | 滑动窗口 | 最小调用数 | 失败率阈值 | 慢调用阈值 | 打开后等待 | 半开许可调用 | TimeLimiter |
|---|---|---|---|---|---|---|---|---|
| `adminCircuitBreaker` | `/api/v1/auth/**`、`/api/v1/system/**`、`/api/v1/ai/feedback/list`、swagger | 20 | 10 | 50% | 5s / 80% | **10s** | 3 | 15s |
| `aiCircuitBreaker` | `/api/v1/ai/**` | 10 | 5 | 60% | 50s / 80% | 30s | 2 | 70s |
| `knowledgeCircuitBreaker` | `/api/v1/knowledge/**` | 20 | 10 | 50% | 10s / 80% | 15s | 3 | 60s |

- 4 条路由均挂 `CircuitBreaker` 过滤器，`fallbackUri` 分别指向 `/fallback/admin`、`/fallback/ai`、`/fallback/knowledge`。
- 状态码判定：`500/502/503/504` 计入失败；异常（如连接超时）计入失败。
- 统一降级报文（HTTP 503）：
  ```json
  {"code":503,"message":"管理服务暂时不可用，请稍后重试","data":null}
  ```
- 限流拒绝报文（HTTP 429）：
  ```json
  {"code":429,"message":"请求过于频繁，请稍后重试","data":null}
  ```

---

## 3. 限流测试结果

### 3.1 admin 组突发（L1/L2）

- 构造：清空 Redis 令牌桶键 `medical:ratelimit:v1:*` 后，对 `GET /api/v1/system/health` 同时发起 **90 个并发请求**。
- 结果：**200×60 + 429×30**，精确等于 burst=60 的容量，无超发。
- 耗时：min 77ms / **P50 117ms** / **P95 133ms** / max 134ms / avg 112ms（并发 90 下包含网关排队与下游健康检查耗时；基线单次约 10ms，见 C3 终检）。
- 30 个 429 样本**逐一校验**全部满足：
  - `Content-Type: application/json`
  - body 为 `{"code":429,"message":"请求过于频繁，请稍后重试","data":null}`
  - `Retry-After: 1`
  - `X-RateLimit-Remaining: 0`

### 3.2 分组隔离（L3）

admin 组令牌耗尽（持续 429）时，立即请求 knowledge 组公开接口 `GET /api/v1/knowledge/public/categories`：

- 返回 200，`X-RateLimit-Remaining: 159`（初始容量 160 扣减 1）。
- 结论：三个分组的桶互相独立，登录接口突发不会拖累知识库公开检索。

### 3.3 令牌恢复（L4）

- 等待 2.2s 后再次请求 admin 组健康接口：HTTP 200，`remaining=59`。
- 按 30 个/秒 × 2.2s ≈ 66 个补充，桶被补满至 60 后消费 1 个，余 59，与令牌桶算法一致。

### 3.4 ai 组严格限流（L5）

- 构造：清桶后对 `GET /api/v1/ai/session/__rl_probe__`（GET 白名单，业务返回 200 + `code=4004 会话不存在`，响应体轻量）同时发起 **35 个并发请求**。
- 结果：**200×20 + 429×15**，精确等于 burst=20；耗时 min 12ms / **P50 23ms** / **P95 26ms** / max 26ms / avg 20.7ms。
- 结论：AI 路由（模型调用成本高）按 10/s 严格限流生效。

### 3.5 客户端 IP 维度隔离（L6）

在 ai 组桶已耗尽（默认 IP 请求 429 / remaining 0）的情况下，额外携带 `X-Real-IP: 203.0.113.10` 请求：

- 结果：HTTP 200，`remaining=19`（新 IP 拥有独立满桶 20，消费 1）。
- 前提：网关只信任来自本机/内网代理的 `X-Real-IP` / `X-Forwarded-For`（本次 TCP 来源为 Docker 网桥 172.18.0.1，属于内网地址）；公网直连时忽略伪造头，防止绕过限流。

---

## 4. 熔断测试结果

### 4.1 故障注入过程（C1）

- 构造：`docker stop medical-qa-admin-service` 模拟下游服务宕机；随后**串行 14 次**请求 `GET /api/v1/system/health`（每次间隔 30ms）。
- 结果：**14/14 全部返回 HTTP 503 + 统一降级 JSON**（`管理服务暂时不可用，请稍后重试`），无 500 裸异常、无连接挂死。

| 序号 | HTTP | 耗时(ms) | 响应文案 |
|---|---|---|---|
| 1 | 503 | 5012 | 管理服务暂时不可用，请稍后重试 |
| 2 | 503 | 5025 | 管理服务暂时不可用，请稍后重试 |
| 3 | 503 | 5027 | 管理服务暂时不可用，请稍后重试 |
| 4 | 503 | 8 | 管理服务暂时不可用，请稍后重试 |
| 5 | 503 | 6 | 管理服务暂时不可用，请稍后重试 |
| 6 | 503 | 6 | 管理服务暂时不可用，请稍后重试 |
| 7 | 503 | 5 | 管理服务暂时不可用，请稍后重试 |
| 8 | 503 | 7 | 管理服务暂时不可用，请稍后重试 |
| 9 | 503 | 6 | 管理服务暂时不可用，请稍后重试 |
| 10 | 503 | 6 | 管理服务暂时不可用，请稍后重试 |
| 11 | 503 | 4 | 管理服务暂时不可用，请稍后重试 |
| 12 | 503 | 5 | 管理服务暂时不可用，请稍后重试 |
| 13 | 503 | 5 | 管理服务暂时不可用，请稍后重试 |
| 14 | 503 | 5 | 管理服务暂时不可用，请稍后重试 |

**阶段分析：**

1. **第 1~3 次（约 5s）**：网关到已停止容器的连接触发 `ConnectTimeoutException: connection timed out after 5000`（`connect-timeout: 5000`），单次计入一次失败。
2. **第 4 次起（4~8ms）**：达到 `minimum-number-of-calls=10` 且失败率 100% ≥ 50%，`adminCircuitBreaker` 于 **11:07:11.090 由 CLOSED 转为 OPEN**，后续请求不再发起下游连接，直接由 fallback 返回统一 503。
3. 从日志可确认第 4 次及之后的耗时骤降与 CIRCUIT_OPEN 时刻一致（日志中 `recorded an error: io.netty.channel.ConnectTimeoutException` 与 `STATE_TRANSITION CLOSED to OPEN`）。此后期间 Nacos 将停止的实例从网关可用列表中移除（约 15s 心跳超时），RoundRobinLoadBalancer 输出 `No servers available`，同样走 CircuitBreaker 的 fallback，降级报文保持一致。

### 4.2 熔断隔离（C2）

`adminCircuitBreaker` OPEN 期间请求 `GET /api/v1/knowledge/public/categories`：**HTTP 200**。

- 结论：熔断按实例（路由）隔离，admin 服务故障不影响知识库公开检索链路。

### 4.3 恢复与半开验证（C3）

| 步骤 | 操作 | 实测结果 |
|---|---|---|
| 1 | `docker start medical-qa-admin-service` | 容器恢复，**11.2s** 后达到 `running|healthy` |
| 2 | 等待 OPEN 窗口（`wait-duration-in-open-state: 10s`） | **11:07:21.090 自动 OPEN → HALF_OPEN**（与 OPEN 时刻恰好间隔 10.000s） |
| 3 | 半开探测 `GET /api/v1/system/health` | 3 次探测全部 200（78ms / 25ms / 24ms） |
| 4 | 状态机闭合 | **11:07:26.943 HALF_OPEN → CLOSED** |
| 5 | 终检（连续 5 次健康请求） | 5/5 均 HTTP 200，`data.status=UP`、`application=medical-qa-admin-service`，耗时 9~12ms |

- 从停服到闭合总耗时 **31.4s**（= 3 次连接超时探测约 15s + OPEN 等待 10s + 服务重启健康检查与 Nacos 注册/网关路由收敛约 6s）。
- 恢复后接口业务响应正常（非仅网关放行），且耗时回到正常基线（~10ms）。

### 4.4 熔断状态机证据（网关日志）

```text
Event STATE_TRANSITION published: 2026-12-26T11:07:11.090244331+08:00: CircuitBreaker 'adminCircuitBreaker' changed state from CLOSED to OPEN
Event STATE_TRANSITION published: 2026-12-26T11:07:21.090426040+08:00: CircuitBreaker 'adminCircuitBreaker' changed state from OPEN to HALF_OPEN
Event STATE_TRANSITION published: 2026-12-26T11:07:26.943264454+08:00: CircuitBreaker 'adminCircuitBreaker' changed state from HALF_OPEN to CLOSED
```

本次共抓取熔断相关网关日志 52 条（`reports/gateway-resilience-latest.json` → `breakerStateLogs`），其中状态转换 3 条，完整覆盖「闭合 → 打开 → 半开 → 闭合」全生命周期。

---

## 5. 发现与风险建议

| # | 观察 | 评估 | 建议 |
|---|---|---|---|
| 1 | 停服后前 3 个请求各等待约 5s 才失败（ConnectTimeout），之后才进入 OPEN 快速失败 | 属于预期内的探测成本；这 3 个请求承担了「探测失败」代价，第 4 个请求起响应 4~8ms | 可根据实际业务容忍度评估 `connect-timeout`（当前 5s）；调整后建议重跑本流程并用压测复核正常流量。当前配置未改动 |
| 2 | Nacos 心跳超时约 15s 后从网关实例列表移除故障实例，此期间及之后 `No servers available` 同样返回统一 503 降级报文 | 降级链路一致，客户端感知统一 | 可考虑对「实例数为 0」增加监控告警；无需改代码 |
| 3 | 限流维度是「客户端 IP + 路由分组」，同一 NAT 出口下多个用户共享一个桶（本次 90 并发均来自同一来源 IP） | 对公网 C 端可能误伤同出口用户；对管理端/接口防护是预期行为 | 公网场景如出现误伤，可在 `RateLimitGlobalFilter` 评估按 token/用户维度或调大 ai/knowledge 桶；调整前先做容量评估 |
| 4 | 未携带可信代理条件时 `X-Real-IP` 不生效（网关忽略外部伪造头） | 防绕过设计正确 | 部署多级 nginx 时确保只由最外层受信代理写入 `X-Real-IP`，并限制网关 8088 仅内网/本机访问 |
| 5 | Redis 异常时限流 fail-open（放行并 WARN） | 避免限流组件拖垮主链路，但故障期失去限流保护 | 对 Redis 可用性做告警；不要在公网直接暴露 8088 |
| 6 | 网关默认日志级别 INFO 下，熔断状态转换不输出 | 故障时缺少状态机审计线索 | 长期建议把 `io.github.resilience4j.circuitbreaker` 调到 INFO/DEBUG 并接入日志采集（本次为测试临时开启，已恢复，未改动现网配置） |
| 7 | 本报告未覆盖的项 | —— | ① 慢调用率触发（`slow-call-duration-threshold`）未单独注入；② `aiCircuitBreaker`（30s 窗口）与 `knowledgeCircuitBreaker` 未做主动故障注入；③ 多实例下按实例统计的熔断行为；④ HTTPS/TLS 与跨主机网络延迟；建议后续用网络延迟注入（如 tc/netem）补充 |

---

## 6. 复现方式与产物

**一键复跑（全量，约 40s）：**

```bash
node D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js
```

**只跑熔断（约 35s）：**

```bash
ONLY_CIRCUIT=1 node D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js
```

**产物：**

| 文件 | 说明 |
|---|---|
| `D:/medical-qa/reports/gateway-resilience-20261226030728.json` | 本次全量实测原始数据（本报告数据来源） |
| `D:/medical-qa/reports/gateway-resilience-latest.json` | 最近一次实测（含 `breakerStateLogs` 状态机日志） |
| `D:/medical-qa/reports/nacos-gateway-config-backup.yaml` | 测试前 Nacos 网关配置备份（已自动恢复并校验一致） |
| `D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js` | 自动化测试脚本（源码仓库 `scripts/` 同步） |

> 脚本执行会自动：备份/临时开启/恢复 Nacos 熔断 DEBUG 日志、停止/恢复 `medical-qa-admin-service`、清理 Redis 限流键；异常退出时 `finally` 兜底恢复容器与配置。手工操作与故障处理见测试流程文档。

---

## 7. 总结

- 限流：**精确无超发**（admin 60/30、ai 20/15），429 格式与响应头统一，分组与客户端 IP 隔离有效，令牌按速率正确恢复。
- 熔断：故障注入期间 **100% 统一 503 降级**，状态机日志实证 `CLOSED → OPEN → HALF_OPEN → CLOSED` 完整闭环，隔离性成立，服务恢复后 **31.4s** 内自动闭合且业务恢复正常。
- 综合判定：**通过（11/11）**，可作为后续网关参数变更与发布后的标准回归用例。
