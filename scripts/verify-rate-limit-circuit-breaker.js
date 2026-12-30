/**
 * 网关限流 + 熔断端到端实测脚本（可复跑）
 *
 * 运行：node D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js
 * 只跑熔断：ONLY_CIRCUIT=1 node D:/medical-qa/scripts/verify-rate-limit-circuit-breaker.js
 * 产出：D:/medical-qa/reports/gateway-resilience-<timestamp>.json
 *
 * 测试内容：
 *   限流 L0~L6：连通性/响应头、admin 突发 90 并发、429 报文格式、分组隔离、
 *               令牌桶恢复、ai 组 35 并发严格限流、X-Real-IP 维度隔离
 *   熔断 C0~C3：基线、停 medical-qa-admin-service 故障注入与降级、熔断隔离、
 *               恢复服务后半开探测回归；期间临时在 Nacos 打开熔断状态 DEBUG 日志，
 *               结束后恢复原配置并抓取网关日志作为状态机证据
 *
 * 注意：熔断测试会短暂停止 medical-qa-admin-service，脚本在 finally 中强制恢复容器与 Nacos 配置。
 */
const fs = require('fs')
const path = require('path')
const { execFileSync } = require('child_process')

const GATEWAY = process.env.GATEWAY || 'http://127.0.0.1:8088'
const NACOS = process.env.NACOS_SERVER_ADDR || '127.0.0.1:8848'
const REPORT_DIR = process.env.REPORT_DIR || 'D:/medical-qa/reports'
const ADMIN_CONTAINER = process.env.ADMIN_CONTAINER || 'medical-qa-admin-service'
const REDIS_CONTAINER = process.env.REDIS_CONTAINER || 'medical-qa-redis'
const GATEWAY_CONTAINER = process.env.GATEWAY_CONTAINER || 'medical-qa-gateway'
const GATEWAY_DATA_ID = 'medical-qa-gateway.yaml'
const RATE_KEY_PATTERN = 'medical:ratelimit:v1:*'
const ONLY_CIRCUIT = process.env.ONLY_CIRCUIT === '1'

const ADMIN_HEALTH = '/api/v1/system/health'
const KNOWLEDGE_PUB = '/api/v1/knowledge/public/categories'
const AI_PROBE = '/api/v1/ai/session/__rl_probe__'

const CHECKS = []
const result = {
  startedAt: new Date().toISOString(),
  gateway: GATEWAY,
  config: {
    rateLimit: {
      admin: { replenishRate: 30, burstCapacity: 60 },
      ai: { replenishRate: 10, burstCapacity: 20 },
      knowledge: { replenishRate: 80, burstCapacity: 160 }
    },
    circuitBreaker: {
      adminCircuitBreaker: { slidingWindowSize: 20, minimumNumberOfCalls: 10, failureRateThreshold: 50, waitDurationInOpenState: '10s', permittedNumberOfCallsInHalfOpenState: 3 },
      aiCircuitBreaker: { slidingWindowSize: 10, minimumNumberOfCalls: 5, failureRateThreshold: 60, waitDurationInOpenState: '30s', permittedNumberOfCallsInHalfOpenState: 2 },
      knowledgeCircuitBreaker: { slidingWindowSize: 20, minimumNumberOfCalls: 10, failureRateThreshold: 50, waitDurationInOpenState: '15s', permittedNumberOfCallsInHalfOpenState: 3 }
    }
  },
  checks: CHECKS,
  scenarios: {}
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const docker = (args) => execFileSync('docker', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], maxBuffer: 16 * 1024 * 1024 }).trim()
const nowMs = () => Date.now()

function check(id, name, ok, detail = '') {
  CHECKS.push({ id, name, pass: Boolean(ok), detail })
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${id} ${name}${detail ? ' :: ' + detail : ''}`)
}

function clearRateLimitKeys() {
  try {
    const out = docker(['exec', REDIS_CONTAINER, 'redis-cli', '--scan', '--pattern', RATE_KEY_PATTERN])
    const keys = out.split(/\r?\n/).map((s) => s.trim()).filter(Boolean)
    if (keys.length) docker(['exec', REDIS_CONTAINER, 'redis-cli', 'del', ...keys])
    return keys.length
  } catch (e) {
    console.warn('WARN 清理限流键失败: ' + e.message)
    return -1
  }
}

async function req(p, opts = {}) {
  const t0 = nowMs()
  const ctrl = new AbortController()
  const timer = setTimeout(() => ctrl.abort(), 15000)
  const headers = Object.assign({ Accept: 'application/json' }, opts.headers || {})
  try {
    const r = await fetch(GATEWAY + p, { method: opts.method || 'GET', headers, signal: ctrl.signal })
    const text = await r.text()
    let body = null
    try { body = JSON.parse(text) } catch { body = text.slice(0, 300) }
    return {
      status: r.status,
      ms: nowMs() - t0,
      remaining: r.headers.get('x-ratelimit-remaining'),
      retryAfter: r.headers.get('retry-after'),
      contentType: r.headers.get('content-type') || '',
      body
    }
  } catch (e) {
    return { status: 0, ms: nowMs() - t0, error: e.message, body: null }
  } finally {
    clearTimeout(timer)
  }
}

function stats(samples) {
  const byStatus = {}
  const ms = samples.map((s) => s.ms).sort((a, b) => a - b)
  for (const s of samples) byStatus[s.status] = (byStatus[s.status] || 0) + 1
  const sum = ms.reduce((a, b) => a + b, 0)
  return {
    total: samples.length,
    byStatus,
    ms: {
      min: ms[0] || 0,
      p50: ms[Math.floor(ms.length * 0.5)] || 0,
      p95: ms[Math.floor(ms.length * 0.95)] || 0,
      max: ms[ms.length - 1] || 0,
      avg: ms.length ? Math.round((sum / ms.length) * 10) / 10 : 0
    }
  }
}

async function burst(label, p, count, opts = {}) {
  const samples = await Promise.all(Array.from({ length: count }, () => req(p, opts)))
  return {
    label, path: p, concurrency: count, ...stats(samples),
    rejectedSamples: samples.filter((s) => s.status === 429)
  }
}

function isRateLimited(s) {
  return s.status === 429 && s.body && s.body.code === 429 && s.body.message === '请求过于频繁，请稍后重试'
}

function isAdminFallback(s) {
  return s.status === 503 && s.body && s.body.code === 503 && typeof s.body.message === 'string' && s.body.message.includes('管理服务暂时不可用')
}

function containerState(name) {
  return docker(['inspect', '-f', '{{.State.Status}}|{{.State.Health.Status}}', name])
}

async function waitForHealthy(name, timeoutMs = 120000) {
  const t0 = nowMs()
  while (nowMs() - t0 < timeoutMs) {
    try {
      const st = containerState(name)
      if (st.startsWith('running|healthy')) return Math.round((nowMs() - t0) / 1000 * 10) / 10
    } catch {}
    await sleep(1000)
  }
  return -1
}

// ---------------------------------------------------------------- Nacos 调试日志开关
async function nacosGetGatewayConfig() {
  const r = await fetch(`http://${NACOS}/nacos/v1/cs/configs?dataId=${encodeURIComponent(GATEWAY_DATA_ID)}&group=DEFAULT_GROUP&tenant=`)
  if (!r.ok) throw new Error('Nacos 读取失败 HTTP ' + r.status)
  return await r.text()
}

async function nacosPublishGatewayConfig(content) {
  const body = new URLSearchParams({ dataId: GATEWAY_DATA_ID, group: 'DEFAULT_GROUP', tenant: '', content, type: 'yaml' })
  const r = await fetch(`http://${NACOS}/nacos/v1/cs/configs`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
    body
  })
  const t = (await r.text()).trim()
  if (r.status !== 200 || !/^(true|ok)$/i.test(t)) throw new Error(`Nacos 发布失败 HTTP ${r.status} ${t.slice(0, 80)}`)
}

async function enableBreakerDebugLog() {
  const original = await nacosGetGatewayConfig()
  fs.mkdirSync(REPORT_DIR, { recursive: true })
  fs.writeFileSync(path.join(REPORT_DIR, 'nacos-gateway-config-backup.yaml'), original, 'utf8')
  if (original.includes('io.github.resilience4j.circuitbreaker')) {
    return { original, changed: false, already: true }
  }
  const anchor = '    org.springframework.cloud.gateway: INFO'
  if (!original.includes(anchor)) throw new Error('配置中未找到 logging.level 锚点')
  const patched = original.replace(anchor, anchor
    + '\n    io.github.resilience4j.circuitbreaker: DEBUG'
    + '\n    org.springframework.cloud.gateway.filter.factory.SpringCloudCircuitBreakerFilterFactory: DEBUG')
  await nacosPublishGatewayConfig(patched)
  for (let i = 0; i < 12; i++) {
    await sleep(500)
    const back = await nacosGetGatewayConfig()
    if (back.includes('io.github.resilience4j.circuitbreaker: DEBUG')) return { original, changed: true, already: false }
  }
  throw new Error('Nacos 配置发布后校验未生效')
}

async function restoreGatewayConfig(original) {
  await nacosPublishGatewayConfig(original)
  for (let i = 0; i < 12; i++) {
    await sleep(500)
    const back = await nacosGetGatewayConfig()
    if (!back.includes('io.github.resilience4j.circuitbreaker') && back.trim() === original.trim()) return true
  }
  return false
}

;(async () => {
  let stoppedForTest = false
  let nacosSession = null
  try {
    console.log('=== 网关限流与熔断实测 ===\n')

    // ------------------------------------------------------------------ 限流
    if (!ONLY_CIRCUIT) {
      console.log('--- A. 限流测试 ---')
      clearRateLimitKeys()
      const l0 = await req(ADMIN_HEALTH)
      result.scenarios.L0_baseline = l0
      check('L0', '网关基线健康与限流响应头', l0.status === 200 && l0.remaining !== null, `status=${l0.status}, X-RateLimit-Remaining=${l0.remaining}`)

      const l1 = await burst('admin 突发 90 并发', ADMIN_HEALTH, 90)
      const l1_200 = l1.byStatus[200] || 0
      const l1_429 = l1.byStatus[429] || 0
      result.scenarios.L1_admin_burst = { ...l1, rejectedSamples: undefined }
      check('L1', 'admin 组 30/s burst=60 突发 90 并发', l1_200 === 60 && l1_429 === 30, `200×${l1_200} + 429×${l1_429}, 平均 ${l1.ms.avg}ms`)

      // 直接校验 L1 突发产生的全部 429 样本，避免顺序补发请求拿到新令牌造成误判
      const l2Samples = l1.rejectedSamples
      const l2_ok = l2Samples.length >= 20 && l2Samples.every(isRateLimited)
        && l2Samples.every((s) => s.retryAfter === '1' && s.remaining === '0')
      result.scenarios.L2_reject_format = {
        checkedSamples: l2Samples.length,
        sampleBody: l2Samples[0]?.body,
        retryAfter: l2Samples[0]?.retryAfter,
        remaining: l2Samples[0]?.remaining,
        ok: l2_ok
      }
      check('L2', '429 统一 JSON 与 Retry-After/RateLimit 头', l2_ok,
        `校验 ${l2Samples.length} 个样本 :: ${JSON.stringify(l2Samples[0]?.body)}`)

      const l3 = await req(KNOWLEDGE_PUB)
      result.scenarios.L3_group_isolation = { adminAfterLimit: 429, knowledge: { status: l3.status, remaining: l3.remaining } }
      check('L3', '分组隔离：admin 桶耗尽不影响 knowledge 组', l3.status === 200 && l3.remaining !== null, `knowledge status=${l3.status}, remaining=${l3.remaining}`)

      await sleep(2200)
      const l4 = await req(ADMIN_HEALTH)
      result.scenarios.L4_token_refill = { waitedMs: 2200, status: l4.status, remaining: l4.remaining }
      check('L4', '令牌桶按 30/s 恢复', l4.status === 200 && Number(l4.remaining) > 0, `等待 2.2s 后 status=${l4.status}, remaining=${l4.remaining}`)

      clearRateLimitKeys()
      const l5 = await burst('ai 突发 35 并发', AI_PROBE, 35)
      result.scenarios.L5_ai_burst = { ...l5, rejectedSamples: undefined }
      check('L5', 'ai 组 10/s burst=20 突发 35 并发', (l5.byStatus[200] || 0) === 20 && (l5.byStatus[429] || 0) === 15,
        `200×${l5.byStatus[200] || 0} + 429×${l5.byStatus[429] || 0}, 平均 ${l5.ms.avg}ms`)

      const l6a = await req(AI_PROBE)
      const l6b = await req(AI_PROBE, { headers: { 'X-Real-IP': '203.0.113.10' } })
      result.scenarios.L6_client_ip_isolation = { defaultIp: { status: l6a.status, remaining: l6a.remaining }, customRealIp: { status: l6b.status, remaining: l6b.remaining } }
      check('L6', '客户端 IP 维度隔离（X-Real-IP）', l6b.status !== 429 && l6b.remaining !== null, `默认IP=${l6a.status}/${l6a.remaining}, 伪造IP=${l6b.status}/${l6b.remaining}`)
    }

    // ------------------------------------------------------------------ 熔断
    console.log('\n--- B. 熔断测试 ---')
    nacosSession = { available: false, changed: false, restored: null, error: null }
    try {
      const enabled = await enableBreakerDebugLog()
      nacosSession = { ...enabled, available: true, error: null }
      await sleep(1500)
    } catch (e) {
      nacosSession.error = e.message
      console.warn('WARN 启用熔断 DEBUG 日志失败（继续黑盒测试）: ' + e.message)
    }
    result.nacosDebugSession = {
      available: nacosSession.available,
      changed: nacosSession.changed,
      alreadyEnabled: Boolean(nacosSession.already),
      error: nacosSession.error
    }

    clearRateLimitKeys()
    const c0 = []
    for (let i = 0; i < 3; i++) c0.push(await req(ADMIN_HEALTH))
    result.scenarios.C0_baseline = stats(c0)
    check('C0', '熔断前基线 3 次健康请求', c0.every((s) => s.status === 200), c0.map((s) => s.status).join(','))

    const before = containerState(ADMIN_CONTAINER)
    const logSinceSec = Math.floor(nowMs() / 1000) - 1
    docker(['stop', ADMIN_CONTAINER])
    stoppedForTest = true
    const stoppedAt = nowMs()
    console.log(`已停止容器 ${ADMIN_CONTAINER}（原状态 ${before}）`)

    const c1Samples = []
    for (let i = 0; i < 14; i++) {
      c1Samples.push(await req(ADMIN_HEALTH))
      await sleep(30)
    }
    const c1Stats = stats(c1Samples)
    const fallbackCount = c1Samples.filter(isAdminFallback).length
    const all503 = c1Samples.every((s) => s.status === 503)
    const first7Avg = Math.round(c1Samples.slice(0, 7).reduce((a, s) => a + s.ms, 0) / 7 * 10) / 10
    const last7Avg = Math.round(c1Samples.slice(7).reduce((a, s) => a + s.ms, 0) / 7 * 10) / 10
    result.scenarios.C1_circuit_open_fallback = {
      ...c1Stats,
      adminFallbackBodyCount: fallbackCount,
      first7AvgMs: first7Avg,
      last7AvgMs: last7Avg,
      sequence: c1Samples.map((s, i) => ({ n: i + 1, status: s.status, ms: s.ms, message: s.body?.message }))
    }
    check('C1', '下游停机故障注入：503 降级 + 快速失败', all503 && fallbackCount >= 10 && last7Avg < first7Avg,
      `503×${c1Stats.byStatus[503] || 0}, fallback JSON×${fallbackCount}, 前7均值 ${first7Avg}ms → 后7均值 ${last7Avg}ms`)

    const c2 = await req(KNOWLEDGE_PUB)
    result.scenarios.C2_breaker_isolation = { admin: c1Samples[c1Samples.length - 1]?.status, knowledge: c2.status }
    check('C2', '熔断实例隔离：admin 熔断期间 knowledge 正常', c2.status === 200, `knowledge status=${c2.status}`)

    // 恢复服务
    docker(['start', ADMIN_CONTAINER])
    stoppedForTest = false
    const healthySeconds = await waitForHealthy(ADMIN_CONTAINER)
    const sinceOpenMs = nowMs() - stoppedAt
    const waitOpenMs = Math.max(0, 11000 - sinceOpenMs)
    if (waitOpenMs > 0) await sleep(waitOpenMs)

    const c3Probes = []
    for (let i = 0; i < 15; i++) {
      const s = await req(ADMIN_HEALTH)
      c3Probes.push({ n: i + 1, status: s.status, ms: s.ms, message: s.body?.message })
      if (c3Probes.length >= 3 && c3Probes.slice(-3).every((x) => x.status === 200)) break
      await sleep(2000)
    }
    const c3Final = []
    for (let i = 0; i < 5; i++) c3Final.push(await req(ADMIN_HEALTH))
    const recoverySeconds = Math.round((nowMs() - stoppedAt) / 1000 * 10) / 10
    result.scenarios.C3_recovery = {
      containerHealthyAfterSec: healthySeconds,
      probes: c3Probes,
      finalChecks: c3Final.map((s) => ({ status: s.status, ms: s.ms, application: s.body?.data?.application })),
      recoverySeconds
    }
    check('C3', '恢复服务后半开探测成功并闭合熔断', c3Final.every((s) => s.status === 200 && s.body?.data?.status === 'UP'),
      `容器 healthy ${healthySeconds}s，总恢复 ${recoverySeconds}s，探测 ${c3Probes.length} 次，最终 5 次全 200`)

    // 抓取网关 DEBUG 日志中的熔断状态机事件
    await sleep(800)
    let logs = ''
    try { logs = docker(['logs', '--since', String(logSinceSec), GATEWAY_CONTAINER]) } catch (e) { logs = '' }
    const breakerLines = logs.split(/\r?\n/)
      .filter((l) => /circuit.?breaker/i.test(l))
      .map((l) => l.replace(/^.*?(INFO|DEBUG|WARN|ERROR)\s+/, '$1 ').slice(0, 300))
    result.breakerStateLogs = {
      captured: breakerLines.length,
      stateTransitions: breakerLines.filter((l) => /changed state from|state machine|transition|is OPEN|is CLOSED|HALF_OPEN/i.test(l)),
      lines: breakerLines.slice(-80)
    }
    console.log(`熔断状态日志：抓到 ${breakerLines.length} 条（含状态关键字 ${result.breakerStateLogs.stateTransitions.length} 条）`)

    clearRateLimitKeys()
    result.finishedAt = new Date().toISOString()
    result.summary = {
      total: CHECKS.length,
      pass: CHECKS.filter((c) => c.pass).length,
      fail: CHECKS.filter((c) => !c.pass).length
    }

    fs.mkdirSync(REPORT_DIR, { recursive: true })
    const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14)
    const file = path.join(REPORT_DIR, `gateway-resilience-${stamp}.json`)
    fs.writeFileSync(file, JSON.stringify(result, null, 2), 'utf8')
    fs.writeFileSync(path.join(REPORT_DIR, 'gateway-resilience-latest.json'), JSON.stringify(result, null, 2), 'utf8')
    console.log(`\n结果：${result.summary.pass}/${result.summary.total} PASS；原始数据已写入 ${file}`)
    process.exitCode = result.summary.fail ? 1 : 0
  } finally {
    if (stoppedForTest) {
      console.warn('恢复被停止的容器 ' + ADMIN_CONTAINER)
      try { docker(['start', ADMIN_CONTAINER]) } catch (e) { console.error('恢复容器失败: ' + e.message) }
    }
    if (nacosSession && nacosSession.changed && nacosSession.original) {
      let restored = false
      try {
        restored = await restoreGatewayConfig(nacosSession.original)
        console.log(`已恢复 Nacos 网关配置（含 DEBUG 日志级别移除）: ${restored ? '成功' : '校验失败'}`)
      } catch (e) {
        console.error('恢复 Nacos 网关配置失败，请手动恢复备份 D:/medical-qa/reports/nacos-gateway-config-backup.yaml: ' + e.message)
      }
      try {
        const latest = path.join(REPORT_DIR, 'gateway-resilience-latest.json')
        const data = JSON.parse(fs.readFileSync(latest, 'utf8'))
        if (data.nacosDebugSession) {
          data.nacosDebugSession.restored = restored
          const json = JSON.stringify(data, null, 2)
          fs.writeFileSync(latest, json, 'utf8')
          const f = data.startedAt.replace(/[-:]/g, '').slice(0, 14)
          const stampFile = path.join(REPORT_DIR, `gateway-resilience-${f}.json`)
          if (fs.existsSync(stampFile)) fs.writeFileSync(stampFile, json, 'utf8')
        }
      } catch {}
    }
  }
})()
