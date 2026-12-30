/**
 * D:/medical-qa 本地部署验收脚本（只读，不修改业务数据）。
 * 运行：node D:/medical-qa/scripts/verify-deployment.js
 */
const fs = require('fs')
const path = require('path')
const net = require('net')
const { execSync } = require('child_process')
const { Client } = require('pg')

const ROOT = 'D:/medical-qa'
const API_PORT = Number(process.env.API_PORT || 8088)
const BACKEND = `http://127.0.0.1:${API_PORT}/api/v1`
const ADMIN = 'http://localhost:5173'
const H5 = 'http://localhost:5174'
const EMB = 'http://127.0.0.1:8090'
let EMB_TOKEN = ''
try {
  const cfg = JSON.parse(fs.readFileSync(path.join(ROOT, 'config/deploy.json'), 'utf8'))
  EMB_TOKEN = cfg?.embedding?.api_key || ''
} catch {}
if (!EMB_TOKEN) {
  try {
    const m = fs.readFileSync(path.join(ROOT, 'deploy/docker/.env'), 'utf8').match(/^EMBEDDING_API_KEY=(.*)$/m)
    if (m) EMB_TOKEN = m[1].trim()
  } catch {}
}

let pass = 0, fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
function portOpen(port) {
  return new Promise((resolve) => {
    const s = net.connect({ host: '127.0.0.1', port }, () => { s.destroy(); resolve(true) })
    s.on('error', () => resolve(false))
    s.setTimeout(1500, () => { s.destroy(); resolve(false) })
  })
}
async function json(url, opts = {}) {
  const r = await fetch(url, opts)
  return { status: r.status, headers: r.headers, body: await r.json().catch(() => null) }
}
async function text(url) {
  const r = await fetch(url)
  return { status: r.status, type: r.headers.get('content-type') || '', body: await r.text() }
}

;(async () => {
  // ---------- A. 五个服务端口 ----------
  for (const [name, port] of [['PostgreSQL', 5432], ['Embedding', 8090], ['Gateway', 8088], ['Admin web', 5173], ['H5 web', 5174]]) {
    check(`A 端口 ${name}(${port}) 监听`, await portOpen(port))
  }

  // ---------- B. 数据库数据完整性 ----------
  const c = new Client({ host: '127.0.0.1', port: 5432, user: 'medical_qa', password: 'CHANGE_ME_DB_PASSWORD', database: 'medical_qa' })
  await c.connect()
  const q = async (sql) => (await c.query(sql)).rows
  const ext = await q("select extversion from pg_extension where extname='vector'")
  check('B pgvector 扩展在新 PG 程序中可用', ext.length === 1, 'version=' + ext[0]?.extversion)
  const col = await q("select format_type(atttypid,atttypmod) t from pg_attribute where attrelid='medical_chunk'::regclass and attname='embedding'")
  check('B embedding 列类型为 vector(512)', col[0]?.t === 'vector(512)', col[0]?.t)
  const stats = (await q(`select (select count(*) from medical_document) docs,
    (select count(*) from medical_document where status='PUBLISHED') published,
    (select count(*) from medical_chunk) chunks,
    (select count(*) from medical_chunk where embedding_status='INDEXED') indexed,
    (select count(*) from v_rag_eligible_chunks) eligible,
    (select count(*) from medical_category) categories`))[0]
  check('B 迁移后文档/分类数据完整', Number(stats.docs) >= 3 && Number(stats.published) >= 3 && Number(stats.categories) === 10, JSON.stringify(stats))
  check('B 切片全部已向量化且白名单一致',
    Number(stats.chunks) === Number(stats.indexed) && Number(stats.indexed) === Number(stats.eligible),
    `chunks=${stats.chunks} indexed=${stats.indexed} eligible=${stats.eligible}`)
  const dim = (await q('select vector_dims(embedding) d from medical_chunk where embedding is not null limit 1'))[0]
  check('B 库内真实向量维度 512', Number(dim?.d) === 512, 'dims=' + dim?.d)
  const zero = (await q(`select round(100.0*count(*) filter (where embedding is null)/nullif(count(*),0),2) pct from medical_chunk`))[0]
  check('B 无空向量', Number(zero?.pct) === 0, 'null_pct=' + zero?.pct)
  await c.end()

  // ---------- C. 后端接口 ----------
  const health = await json(BACKEND + '/system/health')
  check('C 后端 health 为 UP', health.body?.code === 200 && health.body?.data?.status === 'UP', 'status=' + health.body?.data?.status)
  const login = await json(BACKEND + '/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'CHANGE_ME_ADMIN_PASSWORD' }) })
  check('C 管理员登录成功', login.body?.code === 200 && !!login.body?.data?.token)
  const token = login.body?.data?.token
  const H = { Authorization: 'Bearer ' + token }
  const cases = [
    ['看板', '/knowledge/dashboard/overview', (d) => typeof d.documentTotal === 'number'],
    ['分类树', '/knowledge/category/tree', (d) => Array.isArray(d) && d.length > 0],
    ['文档分页', '/knowledge/document/page', (d) => Array.isArray(d.records)],
    ['标签分页', '/knowledge/tag', (d) => Array.isArray(d.records)],
    ['待审', '/knowledge/review/todo', (d) => Array.isArray(d.records)],
    ['解析任务', '/knowledge/parse/tasks', (d) => Array.isArray(d.records)],
    ['操作日志', '/knowledge/audit-log/page', (d) => Array.isArray(d.records)]
  ]
  for (const [name, p, ok] of cases) {
    const r = await json(BACKEND + p, { headers: H })
    check(`C ${name}接口`, r.body?.code === 200 && ok(r.body.data), 'code=' + r.body?.code)
  }
  const status = await json(BACKEND + '/knowledge/vectorization/status', { headers: H })
  const s = status.body?.data || {}
  check('C 向量化状态为语义模型 512 维 / 覆盖率 100%',
    status.body?.code === 200 && String(s.provider).includes('bge-small-zh') &&
    s.dimension === 512 && s.dbVectorType === 'vector(512)' && Number(s.coverage) === 100 && Number(s.pending) === 0,
    JSON.stringify({ provider: s.provider, dimension: s.dimension, db: s.dbVectorType, coverage: s.coverage, pending: s.pending }))
  const search = await json(BACKEND + '/knowledge/rag/search?question=' + encodeURIComponent('血压长期偏高该怎么判断') + '&topK=5', { headers: H })
  check('C 混合检索命中且含向量分', search.body?.code === 200 && (search.body.data || []).length > 0 && (search.body.data || []).some((h) => h.vectorScore > 0))
  const chat = await json(BACKEND + '/ai/chat', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ question: '什么是高血压？' }) })
  const refs = chat.body?.data?.references || []
  check('C AI 问答引用真实雪花 ID', chat.body?.code === 200 && refs.length > 0 && refs.every((r) => !String(r.chunkId).startsWith('MOCK-')), 'refs=' + refs.map((r) => r.chunkId).join(','))

  // ---------- D. 语义模型服务 ----------
  const embHealth = await json(EMB + '/health')
  check('D 语义服务 health 为 ok', embHealth.body?.status === 'ok' && embHealth.body?.dimension === 512, JSON.stringify(embHealth.body))
  const emb = await json(EMB + '/v1/embeddings', { method: 'POST', headers: { 'Content-Type': 'application/json', ...(EMB_TOKEN ? { Authorization: 'Bearer ' + EMB_TOKEN } : {}) }, body: JSON.stringify({ input: ['高血压是动脉血压持续升高的慢性疾病', '血压长期偏高如何判断', '血常规包含白细胞与血小板指标'] }) })
  const vecs = (emb.body?.data || []).map((x) => x.embedding)
  let near = 0, far = 0
  if (vecs.length === 3) {
    const cos = (a, b) => a.reduce((s, v, i) => s + v * b[i], 0)
    near = cos(vecs[0], vecs[1]); far = cos(vecs[0], vecs[2])
  }
  check('D 语义模型 512 维且近义句相似度更高', vecs.length === 3 && vecs[0].length === 512 && near > far, `near=${near.toFixed(4)} far=${far.toFixed(4)}`)

  // ---------- E. 静态站点与 /api 代理 ----------
  for (const [name, base] of [['管理后台', ADMIN], ['小程序 H5', H5]]) {
    const idx = await text(base + '/')
    check(`E ${name} 首页返回静态 index.html`,
      idx.status === 200 && idx.body.includes('<!DOCTYPE html>') &&
      idx.body.includes('<div id="app">') && idx.body.includes('<script'), 'status=' + idx.status)
    const assetDir = path.join(ROOT, 'app', name === '管理后台' ? 'admin' : 'h5', 'assets')
    const js = fs.readdirSync(assetDir).find((f) => f.endsWith('.js'))
    const jsRes = await text(base + '/assets/' + js)
    check(`E ${name} JS 资源可访问且 MIME 正确`, jsRes.status === 200 && /javascript/.test(jsRes.type) && jsRes.body.length > 1000, 'type=' + jsRes.type)
    const proxied = await json(base + '/api/v1/system/health')
    check(`E ${name} /api 代理到后端`, proxied.body?.code === 200 && proxied.body?.data?.status === 'UP')
  }
  const pub = await json(H5 + '/api/v1/knowledge/public/categories')
  check('E H5 代理可访问免认证 C 端分类', pub.body?.code === 200 && Array.isArray(pub.body.data) && pub.body.data.length > 0)
  const h5Search = await json(H5 + '/api/v1/knowledge/public/search?keyword=' + encodeURIComponent('高血压'))
  check('E H5 代理可检索已发布知识', h5Search.body?.code === 200 && (h5Search.body?.data?.records || []).length > 0)

  // ---------- F. 部署文件清单 ----------
  const files = [
    'app/embedding-service/app.py', 'app/models/bge-small-zh/model_optimized.onnx',
    'app/admin/index.html', 'app/h5/index.html',
    'bin/jdk-21/bin/java.exe', 'bin/maven-3.9.9/bin/mvn.cmd',
    'config/deploy.json', 'config/settings.xml',
    'sql/init.sql', 'sql/migration/V1__pgvector_embedding.sql', 'sql/migration/V2__phase2_knowledge_management.sql',
    'sql/migration/V3__embedding_semantic_512.sql',
    'deploy/docker/docker-compose.yml', 'deploy/docker/Dockerfile.embedding',
    'deploy/docker/Dockerfile.gateway', 'deploy/docker/Dockerfile.service',
    'app/medical-qa-gateway-1.0.0.jar',
    'app/medical-ai-knowledge-service-1.0.0.jar', 'app/medical-ai-mini-service-1.0.0.jar', 'app/medical-ai-admin-service-1.0.0.jar',
    'nacos-config/medical-qa-knowledge-service.yaml', 'nacos-config/medical-qa-mini-service.yaml', 'nacos-config/medical-qa-admin-service.yaml',
    'nacos-config/medical-qa-gateway.yaml',
    'scripts/init-nacos-config.js',
    'medical-qa-admin/package.json', 'medical-qa-miniprogram/package.json'
  ]
  const missing = files.filter((f) => !fs.existsSync(path.join(ROOT, f)))
  check('F 关键部署文件齐全', missing.length === 0, missing.length ? 'missing=' + missing.join(',') : files.length + ' files')
  const mpAppJson = path.join(ROOT, 'medical-qa-miniprogram/dist/build/mp-weixin/app.json')
  const appJson = fs.existsSync(mpAppJson) ? JSON.parse(fs.readFileSync(mpAppJson, 'utf8')) : {}
  check('F 小程序产物 8 页面 + 3 tabBar（medical-qa-miniprogram/dist/build/mp-weixin）',
    appJson.pages?.length === 8 && (appJson.tabBar?.list || []).length === 3)
  check('F 设计文档已归档', fs.readdirSync(path.join(ROOT, 'docs')).filter((f) => f.endsWith('.md')).length >= 10)
  check('F 数据库数据目录位于部署目录', fs.existsSync(path.join(ROOT, 'data/postgres/PG_VERSION')))
  let dockerRunning = 0
  try {
    const out = execSync('docker compose -f "' + ROOT + '/deploy/docker/docker-compose.yml" ps --format "{{.Status}}"',
      { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] })
    dockerRunning = out.trim().split(/\r?\n/).filter((s) => s.startsWith('Up')).length
  } catch {}
  check('F Docker 13 容器运行（Nacos+Gateway+3 后端微服务+6 基础设施/前端+ES/Kibana）',
    dockerRunning >= 13, `dockerUp=${dockerRunning}`)

  console.log(`\n=== 部署验收 ${pass} PASS / ${fail} FAIL ===`)
  process.exit(fail ? 1 : 0)
})().catch((e) => { console.error('ERROR', e); process.exit(1) })
