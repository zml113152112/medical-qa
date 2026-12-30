const fs = require('fs')
const { Client } = require('pg')

const API_PORT = Number(process.env.API_PORT || 8088)
const BASE = `http://127.0.0.1:${API_PORT}/api/v1`
const PROXY = 'http://localhost:5173/api/v1'
const FILE = 'C:/Users/zml/AppData/Local/Temp/mqa-pg/phase3-knowledge.txt'
let pass = 0, fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
async function req(path, { method = 'GET', token, body, form, base = BASE } = {}) {
  const headers = { ...(token ? { Authorization: 'Bearer ' + token } : {}) }
  if (body) headers['Content-Type'] = 'application/json'
  const res = await fetch(base + path, {
    method, headers,
    body: form || (body ? JSON.stringify(body) : undefined)
  })
  return res.json()
}
async function sleep(ms) { return new Promise((r) => setTimeout(r, ms)) }

async function sql(text) {
  const c = new Client({ host: '127.0.0.1', port: 5432, user: 'medical_qa', password: 'CHANGE_ME_DB_PASSWORD', database: 'medical_qa' })
  await c.connect()
  try { return (await c.query(text)).rows } finally { await c.end() }
}

;(async () => {
  // 1. 登录
  const login = await req('/auth/login', { method: 'POST', body: { username: 'admin', password: 'CHANGE_ME_ADMIN_PASSWORD' } })
  check('01 登录成功', login.code === 200 && !!login.data?.token)
  const token = login.data.token

  // 2. 回填前状态（空库）
  const s0 = await req('/knowledge/vectorization/status', { token })
  check('02 回填状态接口可用（供应商 local-hash-1536）',
    s0.code === 200 && s0.data.provider === 'local-hash-1536' && s0.data.dimension === 1536,
    JSON.stringify(s0.data?.provider))
  check('03 检索实现为 pgvector', s0.data.retriever === 'pgvector', s0.data.retriever)

  // 3. 分类
  const tree = await req('/knowledge/category/tree', { token })
  const first = tree.data?.[0]
  check('04 分类树可用', tree.code === 200 && !!first?.id, 'id=' + first?.id)

  // 4. 上传中文知识文档
  const fd = new FormData()
  const buf = fs.readFileSync(FILE)
  fd.append('file', new Blob([buf], { type: 'text/plain' }), 'phase3-knowledge.txt')
  fd.append('title', '第三阶段 RAG 联调知识手册')
  fd.append('categoryId', first.id)
  fd.append('source', '联调测试资料')
  fd.append('publisher', '医疗知识库联调中心')
  fd.append('version', 'v1.0')
  fd.append('effectiveDate', '2026-01-01')
  fd.append('expireDate', '2028-12-31')
  const up = await req('/knowledge/document/upload', { method: 'POST', token, form: fd })
  check('05 上传文档返回 parseTaskId', up.code === 200 && !!up.data?.parseTaskId, 'code=' + up.code + ',msg=' + up.message)
  const docId = up.data?.documentId
  const taskId = up.data?.parseTaskId

  // 5. 轮询解析
  let task = null
  for (let i = 0; i < 40; i++) {
    const r = await req('/knowledge/parse/task/' + taskId, { token })
    task = r.data
    if (task?.status === 'PARSED' || task?.status === 'FAILED') break
    await sleep(500)
  }
  check('06 异步解析 PARSED 且生成切片', task?.status === 'PARSED' && task.chunkCount > 0,
    'status=' + task?.status + ',chunks=' + task?.chunkCount)

  // 6. 审核 → 发布
  const rev = await req(`/knowledge/document/${docId}/review`, {
    method: 'POST', token, body: { result: 'APPROVED', opinion: '联调资料，符合科普要求' }
  })
  check('07 审核通过', rev.code === 200 && rev.data?.result === 'APPROVED')
  const pub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
  check('08 发布成功且切片进入白名单', pub.code === 200 && pub.data?.eligibleChunkCount > 0,
    'eligible=' + pub.data?.eligibleChunkCount)

  // 7. 回填前状态
  const s1 = await req('/knowledge/vectorization/status', { token })
  check('09 回填前 pending > 0', s1.code === 200 && s1.data.pending > 0,
    'pending=' + s1.data?.pending + ',total=' + s1.data?.total)

  // 8. 增量回填
  const back = await req('/knowledge/vectorization/backfill', { method: 'POST', token, body: { force: false, limit: 100 } })
  check('10 增量回填成功且 indexed = 切片数',
    back.code === 200 && back.data.indexed === task.chunkCount && back.data.failed === 0,
    `scanned=${back.data?.scanned},indexed=${back.data?.indexed},failed=${back.data?.failed}`)

  // 9. 库内向量校验
  const rows = await sql(`SELECT count(*) AS n, min(vector_dims(embedding)) AS dmin, max(vector_dims(embedding)) AS dmax
                          FROM medical_chunk WHERE embedding IS NOT NULL AND embedding_status='INDEXED'`)
  check('11 库内向量为 1536 维且全部 INDEXED',
    Number(rows[0].n) === task.chunkCount && rows[0].dmin === 1536 && rows[0].dmax === 1536,
    JSON.stringify(rows[0]))
  const dist = await sql(`SELECT 1 - (embedding <=> (SELECT embedding FROM medical_chunk WHERE embedding IS NOT NULL LIMIT 1)) AS sim
                          FROM medical_chunk WHERE embedding IS NOT NULL LIMIT 1`)
  check('12 pgvector 余弦距离可计算', Number(dist[0].sim) > 0.99, 'sim=' + dist[0].sim)

  // 10. 回填后状态与覆盖率
  const s2 = await req('/knowledge/vectorization/status', { token })
  check('13 覆盖率 100% 且 lastResult 留痕',
    s2.code === 200 && Number(s2.data.coverage) === 100 && s2.data.lastResult?.indexed === task.chunkCount,
    'coverage=' + s2.data?.coverage)

  // 11. 混合检索调试
  const search = await req('/knowledge/rag/search?question=' + encodeURIComponent('什么是高血压') + '&topK=5', { token })
  const hits = search.data || []
  check('14 混合检索返回白名单切片', search.code === 200 && hits.length > 0, 'hits=' + hits.length)
  check('15 命中含词法分与向量分', hits.some((h) => h.lexicalScore > 0) && hits.some((h) => h.vectorScore > 0),
    JSON.stringify(hits.slice(0, 2).map((h) => [h.lexicalScore, h.vectorScore, h.score])))
  check('16 命中含来源与版本等可追溯字段',
    hits.every((h) => h.chunkId && h.documentId && h.publisher && h.version && h.sourcePage))

  // 12. AI 问答引用真实切片
  const chat = await req('/ai/chat', { method: 'POST', body: { question: '什么是高血压？' } })
  const refs = chat.data?.references || []
  check('17 AI 问答成功且引用真实切片（非 MOCK）',
    chat.code === 200 && refs.length > 0 && refs.every((r) => !String(r.chunkId).startsWith('MOCK-')),
    'refs=' + JSON.stringify(refs.map((r) => r.chunkId)))

  // 13. 前端代理调用新接口
  const proxyStatus = await req('/knowledge/vectorization/status', { token, base: PROXY })
  const proxySearch = await req('/knowledge/rag/search?question=' + encodeURIComponent('血常规') + '&topK=3', { token, base: PROXY })
  check('18 Vite 代理可访问第三阶段接口',
    proxyStatus.code === 200 && proxySearch.code === 200 && (proxySearch.data || []).length > 0)

  // 14. 下线后白名单过滤
  const off = await req(`/knowledge/document/${docId}/offline`, { method: 'POST', token, body: { reason: '联调白名单过滤验证' } })
  check('19 下线成功', off.code === 200)
  const after = await req('/knowledge/rag/search?question=' + encodeURIComponent('什么是高血压') + '&topK=5', { token })
  check('20 下线后混合检索不再返回该知识', after.code === 200 && (after.data || []).length === 0,
    'hits=' + (after.data || []).length)
  const chatAfter = await req('/ai/chat', { method: 'POST', body: { question: '什么是高血压？' } })
  check('21 下线后问答不再引用该文档',
    (chatAfter.data?.references || []).every((r) => String(r.documentId) !== String(docId)))

  // 15. 重新发布并全量重建（切换模型场景）
  const repub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
  check('22 重新发布成功', repub.code === 200)
  const reindex = await req('/knowledge/vectorization/reindex', { method: 'POST', token, body: { limit: 1000 } })
  check('23 全量重建成功（force=true）',
    reindex.code === 200 && reindex.data.force === true && reindex.data.indexed === task.chunkCount,
    `indexed=${reindex.data?.indexed},failed=${reindex.data?.failed}`)

  console.log(`\n=== 第三阶段联调 ${pass} PASS / ${fail} FAIL ===`)
  process.exit(fail === 0 ? 0 : 1)
})().catch((e) => { console.error('ERROR', e); process.exit(1) })
