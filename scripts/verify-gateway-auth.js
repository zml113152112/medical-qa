/**
 * 第五阶段验收：Nacos 注册/配置中心 + Spring Cloud Gateway 登录保护与角色权限校验。
 * 运行：node D:/medical-qa/scripts/verify-gateway-auth.js
 *
 * 说明：
 * - 通过网关（8088）验证登录 / 白名单 / 401 / 403 / 登出失效；
 * - 通过 Nacos OpenAPI 验证配置文件已托管、服务已注册；
 * - REVIEWER / USER 探针令牌直接写入 Redis（与后端登录写入格式一致），测试后清理，不写入数据库。
 */
const net = require('net')
const fs = require('fs')
const path = require('path')
const { execSync } = require('child_process')

const ROOT = path.join(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config/deploy.json'), 'utf8'))
const GATEWAY = `http://127.0.0.1:${process.env.GATEWAY_PORT || CFG.ports.gateway || 8088}`
const NACOS = process.env.NACOS_SERVER_URL || 'http://127.0.0.1:8848'
const API = GATEWAY + '/api/v1'
const TOKEN_PREFIX = CFG.gateway?.token_key_prefix || 'medical:auth:token:'
const PROBE_REVIEWER = 'probe-reviewer-token-0001'
const PROBE_USER = 'probe-user-token-0002'

let pass = 0
let fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
function portOpen(port) {
  return new Promise((resolve) => {
    const s = net.connect({ host: '127.0.0.1', port }, () => { s.destroy(); resolve(true) })
    s.on('error', () => resolve(false))
    s.setTimeout(1200, () => { s.destroy(); resolve(false) })
  })
}
async function json(url, opts = {}) {
  try {
    const r = await fetch(url, opts)
    return { status: r.status, body: await r.json().catch(() => null) }
  } catch (e) {
    return { status: 0, body: null, error: String(e.message || e) }
  }
}
function redisCli(args, input) {
  try {
    return execSync(`docker exec -i medical-qa-redis redis-cli ${args}`, {
      input: input === undefined ? undefined : String(input),
      encoding: 'utf8',
      stdio: ['pipe', 'pipe', 'ignore'],
    }).trim()
  } catch (e) {
    return ''
  }
}
function sharedTokenJson(token, roleCode, roleName) {
  return JSON.stringify({
    id: '900000000000000001',
    username: token === PROBE_REVIEWER ? 'probe_reviewer' : 'probe_user',
    nickname: roleName,
    roleCode,
    roleName,
    token,
    expireAt: Date.now() + 10 * 60 * 1000,
  })
}
function writeProbeToken(token, roleCode, roleName) {
  // redis-cli -x 从 stdin 读取最后一个参数（value），避免 Windows 命令行引号转义 JSON 的问题
  redisCli(`-x SET ${TOKEN_PREFIX}${token}`, sharedTokenJson(token, roleCode, roleName))
  redisCli(`EXPIRE ${TOKEN_PREFIX}${token} 600`)
}

;(async () => {
  // ---------- A. 基础设施：网关端口 / Nacos 状态 / 配置 / 服务注册 ----------
  check(`A 网关端口 ${CFG.ports.gateway || 8088} 监听`, await portOpen(Number(CFG.ports.gateway || 8088)))

  const state = await json(NACOS + '/nacos/v3/admin/core/state')
  check('A Nacos 服务端状态可达', state.status === 200, `HTTP ${state.status}`)

  const gwConf = await json(NACOS + '/nacos/v3/client/cs/config?dataId=medical-qa-gateway.yaml&groupName=DEFAULT_GROUP&namespaceId=public')
  const gwContent = gwConf.body?.data?.content || ''
  check('A Nacos 配置 medical-qa-gateway.yaml 已托管',
    gwConf.body?.code === 0 && gwContent.includes('gateway:') && gwContent.includes('permit-paths') && gwContent.includes('/api/v1/auth/login'),
    `${gwContent.length} 字符`)

  for (const dataId of ['medical-qa-knowledge-service.yaml', 'medical-qa-mini-service.yaml', 'medical-qa-admin-service.yaml']) {
    const conf = await json(NACOS + '/nacos/v3/client/cs/config?dataId=' + dataId + '&groupName=DEFAULT_GROUP&namespaceId=public')
    const content = conf.body?.data?.content || ''
    check(`A Nacos 配置 ${dataId} 已托管`,
      conf.body?.code === 0 && content.includes('datasource:') && content.includes('medical:'),
      `${content.length} 字符`)
  }

  for (const svc of ['medical-qa-knowledge-service', 'medical-qa-mini-service', 'medical-qa-admin-service', 'medical-qa-gateway']) {
    const inst = await json(NACOS + '/nacos/v3/client/ns/instance/list?serviceName=' + svc + '&groupName=DEFAULT_GROUP')
    const list = inst.body?.data || []
    check(`A 服务 ${svc} 已注册且实例健康`,
      list.length >= 1 && list.every((i) => i.healthy === true),
      list.map((i) => `${i.ip}:${i.port}`).join(','))
  }

  // ---------- B. 登录保护：白名单 / 401 ----------
  const health = await json(API + '/system/health')
  check('B 白名单 /api/v1/system/health 免登录可访问', health.body?.code === 200 && health.body?.data?.status === 'UP')

  const pub = await json(API + '/knowledge/public/categories')
  check('B 白名单 /api/v1/knowledge/public/** 免登录可访问', pub.body?.code === 200 && Array.isArray(pub.body?.data))

  const chat = await json(API + '/ai/chat', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ question: '什么是高血压？' }),
  })
  const refs = chat.body?.data?.references || []
  check('B 白名单 /api/v1/ai/chat 免登录可访问（mini→knowledge Dubbo 召回生效）',
    chat.body?.code === 200 && !!chat.body?.data?.answer && refs.length >= 1,
    `refs=${refs.length}, provider=${chat.body?.data?.provider || '-'}`)

  // 方法级白名单：只放行小程序/H5 内容接口的指定方法
  const history = await json(API + '/ai/history?limit=1')
  check('B 方法级白名单 GET /api/v1/ai/history 免登录可访问（小程序会话历史）',
    history.status === 200 && history.body?.code === 200)

  const sessionProbe = await json(API + '/ai/session/probe-not-exist')
  check('B 方法级白名单 GET /api/v1/ai/session/{id} 免登录到达后端（非 401/403）',
    sessionProbe.status === 200 && ![401, 403].includes(sessionProbe.body?.code),
    `code=${sessionProbe.body?.code}`)

  const chatGet = await json(API + '/ai/chat')
  check('B 白名单按方法生效：GET /api/v1/ai/chat（仅放行 POST）被拦截返回 401',
    chatGet.body?.code === 401, `code=${chatGet.body?.code}`)

  // 收紧项：系统信息、接口文档不再匿名放行
  const sysInfoAnon = await json(API + '/system/info')
  check('B 系统信息 /api/v1/system/info 已移出白名单返回 401',
    sysInfoAnon.body?.code === 401, `code=${sysInfoAnon.body?.code}`)

  const docsAnon = await json(GATEWAY + '/v3/api-docs')
  check('B 接口文档 /v3/api-docs 已移出白名单返回 401（防接口清单泄露）',
    docsAnon.body?.code === 401, `code=${docsAnon.body?.code}`)

  const noToken = await json(API + '/knowledge/document/page')
  check('B 受保护接口无 token 被网关拦截返回 401', noToken.status === 200 && noToken.body?.code === 401, `code=${noToken.body?.code}`)

  const fake = await json(API + '/auth/current', { headers: { Authorization: 'Bearer fake-token-123' } })
  check('B 伪造 token 被网关拦截返回 401', fake.body?.code === 401, `code=${fake.body?.code}`)

  const badScheme = await json(API + '/knowledge/document/page', { headers: { Authorization: 'Basic abc' } })
  check('B 非 Bearer 认证头被拒绝返回 401', badScheme.body?.code === 401, `code=${badScheme.body?.code}`)

  // ---------- C. 登录 + Redis 共享令牌 ----------
  const login = await json(API + '/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: CFG.admin.username, password: CFG.admin.password }),
  })
  const token = login.body?.data?.token || ''
  check('C 经网关登录成功并签发令牌', login.body?.code === 200 && token.length >= 16, `role=${login.body?.data?.user?.roleCode}`)

  const ttl = Number(redisCli(`TTL ${TOKEN_PREFIX}${token}`) || -2)
  check('C 登录令牌写入 Redis 共享存储（网关/后端共享）', ttl > 0, `TTL=${ttl}s`)

  const H = { Authorization: 'Bearer ' + token }
  const adminPage = await json(API + '/knowledge/document/page', { headers: H })
  check('C ADMIN 访问受保护接口成功', adminPage.body?.code === 200 && Array.isArray(adminPage.body?.data?.records), `docs=${adminPage.body?.data?.total}`)

  const current = await json(API + '/auth/current', { headers: H })
  check('C 网关放行后 /auth/current 返回当前用户', current.body?.code === 200 && current.body?.data?.username === CFG.admin.username)

  // 收紧项：系统信息与接口文档仍可供 ADMIN 使用（登录后可达）
  const adminInfo = await json(API + '/system/info', { headers: H })
  check('C ADMIN 可访问系统信息 /api/v1/system/info',
    adminInfo.body?.code === 200 && adminInfo.body?.data?.name === 'medical-qa-admin-service',
    `name=${adminInfo.body?.data?.name}`)

  const adminDocs = await json(GATEWAY + '/v3/api-docs', { headers: H })
  check('C ADMIN 可访问接口文档 /v3/api-docs',
    adminDocs.status === 200 && !!(adminDocs.body?.openapi || adminDocs.body?.swagger),
    `openapi=${adminDocs.body?.openapi || '-'}`)

  // ---------- D. 角色权限校验（403）----------
  writeProbeToken(PROBE_REVIEWER, 'REVIEWER', '医学审核员')
  writeProbeToken(PROBE_USER, 'USER', '小程序用户')
  const HR = { Authorization: 'Bearer ' + PROBE_REVIEWER }
  const HU = { Authorization: 'Bearer ' + PROBE_USER }

  const revRead = await json(API + '/knowledge/document/page', { headers: HR })
  check('D REVIEWER 可读知识库（GET /knowledge/**）', revRead.body?.code === 200, `code=${revRead.body?.code}`)

  const revWrite = await json(API + '/knowledge/category', {
    method: 'POST', headers: { ...HR, 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: '越权测试分类' }),
  })
  check('D REVIEWER 写知识库被网关拦截返回 403', revWrite.body?.code === 403, `code=${revWrite.body?.code}`)

  const revFeedback = await json(API + '/ai/feedback/list', { headers: HR })
  check('D REVIEWER 访问管理端反馈列表被拦截返回 403', revFeedback.body?.code === 403, `code=${revFeedback.body?.code}`)

  const userRead = await json(API + '/knowledge/document/page', { headers: HU })
  check('D USER 访问知识库被网关拦截返回 403', userRead.body?.code === 403, `code=${userRead.body?.code}`)

  const userCurrent = await json(API + '/auth/current', { headers: HU })
  check('D USER 可访问任意登录角色接口 /auth/current', userCurrent.body?.code === 200 && userCurrent.body?.data?.roleCode === 'USER')

  // 收紧项：系统信息、接口文档、AI 非白名单接口仅 ADMIN，REVIEWER/USER 返回 403
  const revInfo = await json(API + '/system/info', { headers: HR })
  check('D REVIEWER 访问系统信息被拦截返回 403', revInfo.body?.code === 403, `code=${revInfo.body?.code}`)

  const revDocs = await json(GATEWAY + '/v3/api-docs', { headers: HR })
  check('D REVIEWER 访问接口文档被拦截返回 403', revDocs.body?.code === 403, `code=${revDocs.body?.code}`)

  const userInfo = await json(API + '/system/info', { headers: HU })
  check('D USER 访问系统信息被拦截返回 403', userInfo.body?.code === 403, `code=${userInfo.body?.code}`)

  const userDocs = await json(GATEWAY + '/v3/api-docs', { headers: HU })
  check('D USER 访问接口文档被拦截返回 403', userDocs.body?.code === 403, `code=${userDocs.body?.code}`)

  const userAiProbe = await json(API + '/ai/internal/probe', { headers: HU })
  check('D USER 访问 AI 非白名单接口被兜底规则拦截返回 403', userAiProbe.body?.code === 403, `code=${userAiProbe.body?.code}`)

  // ---------- E. 登出失效 + 后端端口不对外暴露 ----------
  const logout = await json(API + '/auth/logout', { method: 'POST', headers: H })
  check('E 经网关登出成功', logout.body?.code === 200 && logout.body?.data === true)
  const afterLogout = await json(API + '/auth/current', { headers: H })
  check('E 登出后旧令牌立即失效返回 401', afterLogout.body?.code === 401, `code=${afterLogout.body?.code}`)
  const cachedAfter = redisCli(`EXISTS ${TOKEN_PREFIX}${token}`)
  check('E 登出后 Redis 共享令牌已删除', cachedAfter === '0', `exists=${cachedAfter}`)

  for (const port of [8080, 8081, 8082, 8083]) {
    check(`E 后端服务端口 ${port} 未对宿主机暴露（只能经网关 8088 访问）`, !(await portOpen(port)))
  }

  // ---------- 清理探针令牌 ----------
  redisCli(`DEL ${TOKEN_PREFIX}${PROBE_REVIEWER} ${TOKEN_PREFIX}${PROBE_USER}`)

  console.log(`\n=== 网关鉴权验收 ${pass} PASS / ${fail} FAIL ===`)
  process.exit(fail ? 1 : 0)
})().catch((e) => { console.error('ERROR', e); process.exit(1) })
