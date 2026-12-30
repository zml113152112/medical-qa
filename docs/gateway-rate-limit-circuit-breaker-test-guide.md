# 网关限流与熔断测试流程

本手册用于**重复执行**网关限流（Redis 令牌桶）与熔断（Resilience4j CircuitBreaker）端到端测试，并产出可归档的数据文件。配套报告见 [`gateway-rate-limit-circuit-breaker-test-report.md`](gateway-rate-limit-circuit-breaker-test-report.md)。

- 测试脚本：`D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js`（源码仓库 `scripts/` 同步）
- 数据产物：`D:/medical-qa/reports/gateway-resilience-<yyyyMMddHHmmss>.json`、`gateway-resilience-latest.json`
- 最近实测结论：11/11 PASS（2026-12-26）

---

## 1. 目的与范围

| 范围 | 内容 |
|---|---|
| 限流 | `admin`（30/s，burst 60）、`ai`（10/s，burst 20）、`knowledge`（80/s，burst 160）三组规则；429 报文、响应头、分组隔离、令牌恢复、IP 维度隔离 |
| 熔断 | `adminCircuitBreaker` 主动故障注入（停 `medical-qa-admin-service`）验证 503 降级、快速失败、知识库路由隔离、恢复后自动半开闭合；状态机日志采集 |
| 不涉及 | 慢调用率注入、ai/knowledge 熔断器主动故障注入、多实例与跨主机网络场景（见第 9 节扩展项） |

---

## 2. 前置检查

执行前逐项确认（全部满足再继续）：

| # | 检查项 | 命令 | 期望 |
|---|---|---|---|
| 1 | 13 个业务容器运行且 healthy | `docker ps --format "table {{.Names}}\t{{.Status}}"` | 全部 `Up ... (healthy)`，含 `medical-qa-gateway`、`medical-qa-admin-service`、`medical-qa-redis`、`medical-qa-nacos` |
| 2 | 网关健康接口正常 | `curl -s -i http://127.0.0.1:8088/api/v1/system/health` | HTTP 200，带 `X-RateLimit-Remaining` 头 |
| 3 | 网关配置基线未漂移 | 查看 Nacos `medical-qa-gateway.yaml` 的 `gateway.rate-limit` 与 `resilience4j` | 与本文第 3 节一致；4 条路由均配置 `CircuitBreaker` + `fallbackUri` |
| 4 | 脚本与 Node 就绪 | `node -v` | ≥ 18（本机 v22.23.4；脚本仅用内置 `fetch`/`fs`/`child_process`，无需 npm 安装） |
| 5 | Nacos 鉴权状态 | `.env` 中 `NACOS_AUTH_ENABLE` | 现网为 `false`（脚本通过 v1 API 匿名读写配置）。若为 `true`，需为脚本的 Nacos 请求补充 `accessToken` 后再执行 |
| 6 | 无正在执行的 CI 构建/部署 | 查看 Jenkins `http://127.0.0.1:8095` 无构建中任务 | 避免测试停服与自动部署互相干扰 |
| 7 | 明确测试窗口 | —— | 故障注入会停止 admin 服务约 30~60s，管理端 5173 登录/系统接口期间不可用；小程序问答（mini 服务）不受影响 |

> 影响面声明：脚本不写业务数据；会临时停止 `medical-qa-admin-service`；会删除 Redis 键 `medical:ratelimit:v1:*`（仅令牌桶状态）；会临时在 Nacos 网关配置追加两行 DEBUG 日志级别，并在 `finally` 中恢复且校验。

---

## 3. 参数基线（Nacos `medical-qa-gateway.yaml`）

### 3.1 限流规则（`gateway.rate-limit.rules`）

| id | 匹配路径 | replenish-rate | burst-capacity | requested-tokens |
|---|---|---|---|---|
| admin | `/api/v1/auth/**`、`/api/v1/system/**`、`/swagger-ui/**`、`/v3/api-docs/**`、`/webjars/**` | 30 | 60 | 1 |
| ai | `/api/v1/ai/**` | 10 | 20 | 1 |
| knowledge | `/api/v1/knowledge/**` | 80 | 160 | 1 |

- 键格式：`medical:ratelimit:v1:<ruleId>:<clientIp>:tokens` 与 `:ts`。
- 匹配顺序：按配置顺序首个命中生效；`methods: []` 表示不限方法。
- 调参：在 Nacos 控制台（`http://localhost:8849`）→ 配置管理 → `medical-qa-gateway.yaml` → 修改 `replenish-rate` / `burst-capacity` → 发布，**无需重启网关**。调参后需同步更新仓库 `deploy/nacos-config/medical-qa-gateway.yaml` 与本手册基线表。

### 3.2 熔断实例（`resilience4j.circuitbreaker.instances`）

| 实例 | 窗口 | 最小调用 | 失败率阈值 | 慢调用阈值 | OPEN 等待 | 半开许可 | TimeLimiter |
|---|---|---|---|---|---|---|---|
| adminCircuitBreaker | 20（COUNT_BASED） | 10 | 50% | 5s / 80% | 10s | 3 | 15s |
| aiCircuitBreaker | 10 | 5 | 60% | 50s / 80% | 30s | 2 | 70s |
| knowledgeCircuitBreaker | 20 | 10 | 50% | 10s / 80% | 15s | 3 | 60s |

- 路由 `CircuitBreaker` 过滤器判定状态码：`500/502/503/504`。
- 降级端点：`GET /fallback/admin|ai|knowledge`（`FallbackController`），统一返回 HTTP 503 + `{"code":503,"message":"<服务名>暂时不可用，请稍后重试","data":null}`。
- 网关下游连接超时：`spring.cloud.gateway.server.webflux.httpclient.connect-timeout: 5000`（影响故障注入时首次失败耗时）。

---

## 4. 一键执行（推荐）

```bash
# 全量：限流 L0~L6 + 熔断 C0~C3（约 40s）
node D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js

# 只跑熔断（约 35s，跳过限流）
ONLY_CIRCUIT=1 node D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js
```

可选环境变量：`GATEWAY`（默认 `http://127.0.0.1:8088`）、`NACOS_SERVER_ADDR`（`127.0.0.1:8848`）、`REPORT_DIR`（`D:/medical-qa/reports`）、`ADMIN_CONTAINER`、`REDIS_CONTAINER`、`GATEWAY_CONTAINER`。

**预期输出：** 11 行 `PASS`（或 `ONLY_CIRCUIT=1` 时 4 行 PASS），末尾：

```text
结果：11/11 PASS；原始数据已写入 D:\medical-qa\reports\gateway-resilience-<时间戳>.json
已恢复 Nacos 网关配置（含 DEBUG 日志级别移除）: 成功
```

退出码：全部通过为 `0`，存在失败为 `1`。

---

## 5. 限流测试步骤（L0~L6）

脚本内置以下步骤；如需手工复现，按表执行。

| 步骤 | 操作 | 断言（判定标准） |
|---|---|---|
| L0 基线 | 清桶后 `GET /api/v1/system/health` 1 次 | HTTP 200 且响应头含 `X-RateLimit-Remaining: 59` |
| L1 admin 突发 | 清桶后对 `/api/v1/system/health` 并发 90 个 GET | 200×60 + 429×30（精确等于 burst 60） |
| L2 429 格式 | 对 L1 产生的全部 429 样本校验 | HTTP 429；body `{"code":429,"message":"请求过于频繁，请稍后重试","data":null}`；`Retry-After: 1`；`X-RateLimit-Remaining: 0` |
| L3 分组隔离 | admin 桶耗尽后 `GET /api/v1/knowledge/public/categories` | HTTP 200，`X-RateLimit-Remaining` 为数字（约 159） |
| L4 令牌恢复 | 等待 2.2s 后 `GET /api/v1/system/health` | HTTP 200，`remaining > 0`（实测 59） |
| L5 ai 突发 | 清桶后对 `/api/v1/ai/session/__rl_probe__` 并发 35 个 GET | 200×20 + 429×15（精确等于 burst 20）；业务返回 `code=4004`（会话不存在）属正常探测响应 |
| L6 IP 隔离 | ai 桶耗尽后，分别以默认 IP、带 `X-Real-IP: 203.0.113.10` 请求探测接口 | 默认 IP：429 / remaining 0；伪造 IP：200 / remaining 19 |

**手工清桶命令（Windows Git Bash / Linux）：**

```bash
# 查看当前桶键
docker exec medical-qa-redis redis-cli --scan --pattern "medical:ratelimit:v1:*"
# 删除全部限流键（可多个 key 一次 del）
docker exec medical-qa-redis redis-cli --scan --pattern "medical:ratelimit:v1:*" | xargs -r docker exec -i medical-qa-redis redis-cli del
```

**手工 429 验证示例：**

```bash
curl -s -i http://127.0.0.1:8088/api/v1/system/health
# 期望（超限时）：
# HTTP/1.1 429 Too Many Requests
# Retry-After: 1
# X-RateLimit-Remaining: 0
# Content-Type: application/json
# {"code":429,"message":"请求过于频繁，请稍后重试","data":null}
```

**判定要点：**
- 计数必须**精确**（60/30、20/15）：多于期望说明令牌桶未原子化或规则未生效；少于期望说明有其它流量/残留令牌干扰，先清桶重测。
- 令牌恢复按 `replenish-rate` 计算：`30/s × 2.2s ≈ 66 > 60`，桶补满后消费 1 余 59。
- 若需验证 knowledge 组自身限流，可将 `burst-capacity` 临时调小（如 50）后并发 80（期望 50/30），测完改回；当前基线未对 knowledge 做突发实测（公开接口仅作隔离对照）。

---

## 6. 熔断测试步骤（C0~C3）

### 6.1 状态机日志开关（脚本自动，可手工执行）

目的：网关默认日志级别 INFO 不输出熔断状态转换；测试期间临时打开 DEBUG 以获取状态机实证，测试后恢复。

脚本流程：
1. `GET /nacos/v1/cs/configs?dataId=medical-qa-gateway.yaml&group=DEFAULT_GROUP` 拉取原配置，保存到 `reports/nacos-gateway-config-backup.yaml`。
2. 在 `logging.level` 的 `org.springframework.cloud.gateway: INFO` 后追加两行：
   ```yaml
       io.github.resilience4j.circuitbreaker: DEBUG
       org.springframework.cloud.gateway.filter.factory.SpringCloudCircuitBreakerFilterFactory: DEBUG
   ```
3. `POST /nacos/v1/cs/configs`（form：`dataId/group/tenant/content/type=yaml`）发布，轮询读取校验已包含 DEBUG 键。
4. 等待 1.5s 让网关热刷新日志级别（日志可见 `Refresh keys changed: [logging.level....]`）。
5. 测试结束（含异常路径）在 `finally` 中回写原配置并校验不含 DEBUG 键；结果写入 `nacosDebugSession.restored=true`。

> 若手工操作，恢复命令如下（PowerShell/Git Bash 用 curl 将备份内容 POST 回 Nacos）：
> ```bash
> curl -s -X POST "http://127.0.0.1:8848/nacos/v1/cs/configs" \
>   --data-urlencode "dataId=medical-qa-gateway.yaml" \
>   --data-urlencode "group=DEFAULT_GROUP" \
>   --data-urlencode "type=yaml" \
>   --data-urlencode "content@D:/medical-qa/reports/nacos-gateway-config-backup.yaml"
> # 期望返回 true；随后 GET 配置确认不再包含 io.github.resilience4j.circuitbreaker
> ```

### 6.2 故障注入与降级验证（C0/C1/C2）

1. **C0 基线**：清桶后连续 3 次 `GET /api/v1/system/health` → 期望全 200。
2. **记录日志起点**：`date +%s` 记下 Unix 秒（脚本自动），用于后续抓取网关日志。
3. **停止下游**：`docker stop medical-qa-admin-service`。
4. **C1 压力探测**：串行 14 次 `GET /api/v1/system/health`（间隔 30ms），记录每次状态码、耗时、响应体。
   - 期望：14/14 HTTP 503 且 `body.code=503`、`message` 含「管理服务暂时不可用」。
   - 期望现象：前几次约 5s（ConnectTimeout），熔断 OPEN 后降至 4~8ms。
5. **C2 隔离验证**：`GET /api/v1/knowledge/public/categories` → 期望 HTTP 200（熔断按实例隔离）。

### 6.3 恢复与半开闭合（C3）

1. `docker start medical-qa-admin-service`。
2. 轮询 `docker inspect -f "{{.State.Status}}|{{.State.Health.Status}}" medical-qa-admin-service` 直到 `running|healthy`（脚本上限 120s，实测约 7~11s）。
3. 从注入开始计时，确保已 ≥11s（覆盖 `wait-duration-in-open-state: 10s`）。
4. 每 2s 发一次 `GET /api/v1/system/health`，直到出现连续 3 次 200（上限 15 次）。
5. 再连续发 5 次终检：全部 200 且 `data.status=UP`、`data.application=medical-qa-admin-service`。

### 6.4 状态机日志校验

```bash
docker logs --since <第 6.2 步的 Unix 秒> medical-qa-gateway 2>&1 | grep -i "CircuitBreaker"
```

期望出现三条状态转换（时间间隔应符合配置）：

```text
CircuitBreaker 'adminCircuitBreaker' changed state from CLOSED to OPEN
CircuitBreaker 'adminCircuitBreaker' changed state from OPEN to HALF_OPEN   # OPEN 后约 10s
CircuitBreaker 'adminCircuitBreaker' changed state from HALF_OPEN to CLOSED # 半开探测成功后
```

脚本会把过滤结果写入报告 JSON 的 `breakerStateLogs`（`lines` 最近 80 条、`stateTransitions` 含关键字条目）。

---

## 7. 判定标准汇总

| 编号 | 通过条件 |
|---|---|
| L0 | 200 且 `X-RateLimit-Remaining` 非空 |
| L1 | `200×60` 且 `429×30` |
| L2 | 校验样本 ≥20 个（实测 30），全部满足统一 429 JSON + `Retry-After: 1` + `X-RateLimit-Remaining: 0` |
| L3 | knowledge 返回 200 且带 `X-RateLimit-Remaining` |
| L4 | 等待 2.2s 后 200 且 `remaining > 0` |
| L5 | `200×20` 且 `429×15` |
| L6 | 默认 IP 非 200（429），伪造 `X-Real-IP` 非 429 且带 `remaining` |
| C0 | 3/3 为 200 |
| C1 | 全部 503；fallback 文案 ≥10 次；后 7 次平均耗时 < 前 7 次平均耗时 |
| C2 | knowledge 200 |
| C3 | 终检 5/5 为 200 且 `data.status=UP` |

---

## 8. 异常处理与回滚

| 现象 | 处理 |
|---|---|
| 脚本中断/失败，admin 仍不可用 | 先确认容器：`docker ps -a --filter name=medical-qa-admin-service`；若 Exited 则 `docker start medical-qa-admin-service`；等待 healthy 与 Nacos 注册（约 15s）后重试健康接口 |
| Nacos 仍带 DEBUG 日志配置 | 检查配置是否含 `io.github.resilience4j.circuitbreaker: DEBUG`；按 6.1 节的 POST 命令用 `reports/nacos-gateway-config-backup.yaml` 回写；或从仓库 `deploy/nacos-config/medical-qa-gateway.yaml` 重新发布（注意：不要用 `init-nacos-config.js` 覆盖带手填 DeepSeek key 的 mini-service 配置，除非确认其保护逻辑生效） |
| 网关凌晨日志量异常增大 | 同上，确认 DEBUG 已还原；网关仅影响日志级别，不影响功能 |
| 限流键残留/计数不准 | 删除 `medical:ratelimit:v1:*` 键后重跑；断言前脚本已自动清桶 |
| 恢复后健康接口持续 503 超过 30s | 优先等 Nacos 实例推送（查看网关日志 `new ips(1) ... medical-qa-admin-service`）；必要时重启网关容器刷新订阅：`docker restart medical-qa-gateway`（期间 API 短暂不可用） |
| CI 构建与测试并发 | 避免在 Jenkins 构建/部署进行时执行；若已发生，等待构建完成后重跑，结果以重跑数据为准 |

---

## 9. 回归节奏与扩展项

- **建议回归时机**：每次修改 `medical-qa-gateway` 代码、调整 `gateway.rate-limit` / `resilience4j` 参数、升级 Spring Cloud / Resilience4j 版本、部署后验收。
- **归档**：保留 `reports/gateway-resilience-<时间戳>.json` 与对应报告结论，便于对比回归。
- **后续扩展（当前未实现）**：
  1. 慢调用率注入：用网络延迟（`tc netem` / 混沌代理）让响应超过 5s 验证慢调用触发 OPEN；
  2. `aiCircuitBreaker`（窗口 10 / 30s 等待）与 `knowledgeCircuitBreaker`（15s 等待）主动故障注入；
  3. 多实例场景：启动 2 个 admin 实例验证单实例故障时负载均衡与熔断按实例统计；
  4. Redis 故障时限流 fail-open 行为验证（停轮询需谨慎，避免影响其它业务缓存，本流程未包含）；
  5. 公网/HTTPS 链路下的限流与超时行为。

---

## 10. 本次实测记录（2026-12-26 11:06:49 ~ 11:07:28）

| 项 | 数据 |
|---|---|
| 脚本 | `node D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js` |
| 结果 | 11/11 PASS，退出码 0 |
| 数据文件 | `D:/medical-qa/reports/gateway-resilience-20261226030728.json` |
| 状态机日志 | CLOSED→OPEN 11:07:11.090；OPEN→HALF_OPEN 11:07:21.090；HALF_OPEN→CLOSED 11:07:26.943 |
| Nacos 调试配置 | 已恢复（`restored=true`） |
| 完整结论 | 见 [`gateway-rate-limit-circuit-breaker-test-report.md`](gateway-rate-limit-circuit-breaker-test-report.md) |
