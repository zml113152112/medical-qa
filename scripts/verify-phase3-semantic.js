// 第三阶段「换成中文语义 Embedding 模型」全链路联调（真实 PG16 + pgvector + 本地 BGE 模型 + 后端 jar + Vite 代理）
const fs = require('fs')
const { Client } = require('pg')

const API_PORT = Number(process.env.API_PORT || 8088)
const BASE = `http://127.0.0.1:${API_PORT}/api/v1`
const PROXY = 'http://localhost:5173/api/v1'
const EMB = 'http://127.0.0.1:8090'
const FILE = 'C:/Users/zml/AppData/Local/Temp/mqa-pg/phase3-semantic-knowledge.txt'
const DIM = 512
let pass = 0, fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
async function req(path, { method = 'GET', token, body, form, base = BASE } = {}) {
  const headers = { ...(token ? { Authorization: 'Bearer ' + token } : {}) }
  if (body) headers['Content-Type'] = 'application/json'
  const res = await fetch(base + path, { method, headers, body: form || (body ? JSON.stringify(body) : undefined) })
  return res.json()
}
async function sql(text) {
  const c = new Client({ host: '127.0.0.1', port: 5432, user: 'medical_qa', password: 'CHANGE_ME_DB_PASSWORD', database: 'medical_qa' })
  await c.connect()
  try { return (await c.query(text)).rows } finally { await c.end() }
}
async function sleep(ms) { return new Promise((r) => setTimeout(r, ms)) }
function cosine(a, b) { let d = 0; for (let i = 0; i < a.length; i++) d += a[i] * b[i]; return d }

;(async () => {
  // 1. 本地语义模型服务
  const health = await (await fetch(EMB + '/health')).json()
  check('01 本地语义模型服务就绪（BGE 中文 512 维）',
    health.status === 'ok' && health.dimension === DIM && health.model.includes('bge-small-zh'),
    JSON.stringify(health))
  const embRes = await (await fetch(EMB + '/v1/embeddings', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ input: [
      '高血压是以体循环动脉血压持续升高为主要特征的慢性疾病',
      '血压长期偏高的诊断标准是什么',
      '血常规检查包含白细胞与血小板指标'
    ] })
  })).json()
  const vecs = (embRes.data || []).map((x) => x.embedding)
  check('02 OpenAI 兼容接口返回归一化 512 维语义向量',
    vecs.length === 3 && vecs.every((v) => v.length === DIM) && Math.abs(Math.sqrt(vecs[0].reduce((s, x) => s + x * x, 0)) - 1) < 0.01)
  const near = cosine(vecs[0], vecs[1]), far = cosine(vecs[0], vecs[2])
  check('03 语义相近句相似度显著高于无关句', near > far + 0.12 && near > 0.6,
    `near=${near.toFixed(4)},far=${far.toFixed(4)}`)

  // 2. 后端状态与维度一致性
  const login = await req('/auth/login', { method: 'POST', body: { username: 'admin', password: 'CHANGE_ME_ADMIN_PASSWORD' } })
  check('04 登录成功', login.code === 200 && !!login.data?.token)
  const token = login.data.token
  const s0 = await req('/knowledge/vectorization/status', { token })
  check('05 后端已切换为语义模型供应商',
    s0.code === 200 && s0.data.provider === 'openai-compatible:BAAI/bge-small-zh-v1.5' && s0.data.dimension === DIM,
    `${s0.data?.provider}/${s0.data?.dimension}`)
  check('06 配置维度 = 库列类型 = vector(512)', s0.data.dbVectorType === 'vector(512)', s0.data?.dbVectorType)
  check('07 检索实现仍为 pgvector 混合检索', s0.data.retriever === 'pgvector')
  const colType = await sql("SELECT format_type(atttypid, atttypmod) AS t FROM pg_attribute WHERE attrelid='medical_chunk'::regclass AND attname='embedding'")
  check('08 V3 迁移已把列改为 vector(512)', colType[0].t === 'vector(512)', colType[0].t)

  // 3. 上传新语义知识文档（内容与旧联调文档不同，避免 3011 文件重复）
  const tree = await req('/knowledge/category/tree', { token })
  const first = tree.data?.[0]
  const fd = new FormData()
  // 每次复跑追加唯一批次标记，避免 3011 文件重复（不改变知识主题）
  const content = fs.readFileSync(FILE, 'utf8') + '\n联调批次 ' + new Date().toISOString() + '：本行仅用于区分文件哈希。\n'
  fd.append('file', new Blob([content], { type: 'text/plain' }), 'phase3-semantic-knowledge.txt')
  fd.append('title', '语义模型联调知识手册')
  fd.append('categoryId', first.id)
  fd.append('source', '语义模型联调资料')
  fd.append('publisher', '医疗知识库联调中心')
  fd.append('version', 'v2.0')
  fd.append('effectiveDate', '2026-01-01')
  fd.append('expireDate', '2028-12-31')
  const up = await req('/knowledge/document/upload', { method: 'POST', token, form: fd })
  check('09 上传文档返回 parseTaskId', up.code === 200 && !!up.data?.parseTaskId, 'code=' + up.code + ',msg=' + up.message)
  const docId = up.data?.documentId, taskId = up.data?.parseTaskId
  let task = null
  for (let i = 0; i < 40; i++) {
    task = (await req('/knowledge/parse/task/' + taskId, { token })).data
    if (task?.status === 'PARSED' || task?.status === 'FAILED') break
    await sleep(500)
  }
  check('10 异步解析 PARSED 且生成切片', task?.status === 'PARSED' && task.chunkCount > 0,
    'status=' + task?.status + ',chunks=' + task?.chunkCount)
  const rev = await req(`/knowledge/document/${docId}/review`, { method: 'POST', token, body: { result: 'APPROVED', opinion: '语义模型联调资料' } })
  check('11 审核通过', rev.code === 200 && rev.data?.result === 'APPROVED')
  const pub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
  check('12 发布成功且切片进入白名单', pub.code === 200 && pub.data?.eligibleChunkCount > 0,
    'eligible=' + pub.data?.eligibleChunkCount)

  // 4. 全量重建（切模型后必须）
  const s1 = await req('/knowledge/vectorization/status', { token })
  check('13 V3 重置后回填队列 pending > 0', s1.code === 200 && s1.data.pending > 0,
    'pending=' + s1.data?.pending + ',total=' + s1.data?.total)
  const reindex = await req('/knowledge/vectorization/reindex', { method: 'POST', token, body: { limit: 1000 } })
  check('14 语义模型全量重建成功且 0 失败',
    reindex.code === 200 && reindex.data.force === true && reindex.data.indexed === reindex.data.scanned && reindex.data.failed === 0,
    `scanned=${reindex.data?.scanned},indexed=${reindex.data?.indexed},failed=${reindex.data?.failed}`)

  // 5. 库内向量真实性校验
  const rows = await sql(`SELECT count(*) AS n, min(vector_dims(embedding)) AS dmin, max(vector_dims(embedding)) AS dmax
                          FROM medical_chunk WHERE embedding IS NOT NULL AND embedding_status='INDEXED'`)
  check('15 库内向量全部为 512 维语义向量',
    Number(rows[0].n) > 0 && rows[0].dmin === DIM && rows[0].dmax === DIM, JSON.stringify(rows[0]))
  const raw = await sql("SELECT embedding::text AS t FROM medical_chunk WHERE embedding IS NOT NULL LIMIT 1")
  const nums = raw[0].t.replace(/[\[\]]/g, '').split(',').map(Number)
  const zeroRatio = nums.filter((x) => x === 0).length / nums.length
  check('16 语义向量为稠密向量（非哈希稀疏桶）', nums.length === DIM && zeroRatio < 0.05,
    `dim=${nums.length},zeroRatio=${(zeroRatio * 100).toFixed(2)}%`)
  const dist = await sql(`SELECT 1 - (embedding <=> (SELECT embedding FROM medical_chunk WHERE embedding IS NOT NULL LIMIT 1)) AS sim
                          FROM medical_chunk WHERE embedding IS NOT NULL LIMIT 1`)
  check('17 pgvector 余弦距离可计算', Number(dist[0].sim) > 0.99, 'sim=' + dist[0].sim)
  const s2 = await req('/knowledge/vectorization/status', { token })
  check('18 覆盖率 100% 且 lastResult 留痕',
    s2.code === 200 && Number(s2.data.coverage) === 100 && s2.data.pending === 0 && !!s2.data.lastResult,
    'coverage=' + s2.data?.coverage)

  // 6. 语义检索效果（近义问句，字面不重叠）
  const q1 = '血液里葡萄糖长期偏高属于哪一类慢性疾病'
  const semantic = await req('/knowledge/rag/search?question=' + encodeURIComponent(q1) + '&topK=5', { token })
  const hits = semantic.data || []
  check('19 语义近义问句可召回内容', semantic.code === 200 && hits.length > 0, 'hits=' + hits.length)
  check('20 召回由向量分驱动（非词法字面匹配）',
    hits.some((h) => h.vectorScore > 0.3) && (hits[0]?.vectorScore || 0) > 0.3,
    `top=[lex=${hits[0]?.lexicalScore},vec=${hits[0]?.vectorScore},score=${hits[0]?.score}]`)
  check('21 首位命中糖尿病/血糖主题（语义相关）',
    /糖尿病|血糖|葡萄糖/.test((hits[0]?.chunkTitle || '') + (hits[0]?.contentPreview || '') + (hits[0]?.documentTitle || '')),
    hits[0]?.chunkTitle)
  const q2 = '血糖长期偏高算慢性代谢病吗'
  const semantic2 = await req('/knowledge/rag/search?question=' + encodeURIComponent(q2) + '&topK=5', { token })
  check('22 另一同义表述命中同一主题切片',
    (semantic2.data || []).some((h) => h.chunkId === hits[0]?.chunkId),
    'top1=' + semantic2.data?.[0]?.chunkTitle)
  check('23 长问句无字面重叠时由语义向量兜底（词法分为 0）',
    hits[0]?.lexicalScore === 0 && hits[0]?.vectorScore > 0.3,
    `lex=${hits[0]?.lexicalScore},vec=${hits[0]?.vectorScore}`)
  const lexicalQ = await req('/knowledge/rag/search?question=' + encodeURIComponent('血常规检查') + '&topK=5', { token })
  check('24 词法召回仍生效且命中含可追溯字段',
    (lexicalQ.data || []).some((h) => h.lexicalScore > 0) &&
    (lexicalQ.data || []).every((h) => h.chunkId && h.documentId && h.publisher && h.version && h.sourcePage))

  // 7. AI 问答与前端代理
  const chat = await req('/ai/chat', { method: 'POST', body: { question: '血糖长期偏高要注意什么？' } })
  const refs = chat.data?.references || []
  check('25 AI 问答引用真实语义检索切片', chat.code === 200 && refs.length > 0 && refs.every((r) => !String(r.chunkId).startsWith('MOCK-')),
    'refs=' + JSON.stringify(refs.map((r) => r.chunkId)))
  const proxyStatus = await req('/knowledge/vectorization/status', { token, base: PROXY })
  const proxySearch = await req('/knowledge/rag/search?question=' + encodeURIComponent('心电图') + '&topK=3', { token, base: PROXY })
  check('26 Vite 代理可访问语义模型配置与检索',
    proxyStatus.code === 200 && proxyStatus.data.dbVectorType === 'vector(512)' && proxySearch.code === 200)

  // 8. 下线白名单过滤 + 增量/全量回填回归
  const off = await req(`/knowledge/document/${docId}/offline`, { method: 'POST', token, body: { reason: '语义模型白名单验证' } })
  check('27 下线成功', off.code === 200)
  const after = await req('/knowledge/rag/search?question=' + encodeURIComponent(q1) + '&topK=10', { token })
  check('28 下线后检索不再返回该文档切片',
    after.code === 200 && (after.data || []).every((h) => String(h.documentId) !== String(docId)))
  const repub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
  check('29 重新发布成功', repub.code === 200)
  const inc = await req('/knowledge/vectorization/backfill', { method: 'POST', token, body: { force: false, limit: 1000 } })
  check('30 增量回填无待办（向量空间未变）', inc.code === 200 && inc.data.scanned === 0,
    'scanned=' + inc.data?.scanned)
  const again = await req('/knowledge/vectorization/reindex', { method: 'POST', token, body: { limit: 1000 } })
  check('31 再次全量重建成功', again.code === 200 && again.data.failed === 0 && again.data.indexed > 0,
    'indexed=' + again.data?.indexed)

  console.log(`\n=== 语义模型联调 ${pass} PASS / ${fail} FAIL ===`)
  process.exit(fail === 0 ? 0 : 1)
})().catch((e) => { console.error('ERROR', e); process.exit(1) })
