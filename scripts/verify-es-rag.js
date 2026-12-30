// RAG 召回合到 Elasticsearch 专项验收（es 双路召回 / 分数归一 / PG 白名单回查闸门 / 事件同步 / 定时补偿 / 降级 / 端到端 / 延迟）
// 用法（在 D:\medical-qa 下）：node scripts\verify-es-rag.js
// 前提：knowledge 容器 RAG_RETRIEVER=es（.env），ES/Kibana 已启动；脚本自带测试数据创建与清理，可重复执行。
const fs = require('fs')
const path = require('path')
const { execSync } = require('child_process')
const { Client } = require('pg')

const ROOT = path.resolve(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'))
const DB = CFG.database
const ADMIN = CFG.admin
const EMB = CFG.embedding || {}
const API = `http://127.0.0.1:${CFG.ports.gateway || 8088}/api/v1`
const ES = `http://127.0.0.1:${CFG.ports.es || 9200}`
const EMB_URL = `http://127.0.0.1:${CFG.ports.embedding || 8090}/v1/embeddings`
const READ = 'medical_chunk_read'
const WRITE = 'medical_chunk_write'

let pass = 0
let fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function req(p, { method = 'GET', token, body, form } = {}) {
  const headers = { ...(token ? { Authorization: 'Bearer ' + token } : {}) }
  if (body) headers['Content-Type'] = 'application/json'
  try {
    const res = await fetch(API + p, { method, headers, body: form || (body ? JSON.stringify(body) : undefined), signal: AbortSignal.timeout(60000) })
    return await res.json()
  } catch (e) {
    return { code: -1, message: String(e.message || e) }
  }
}

async function es(method, p, body) {
  const headers = {}
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  try {
    const res = await fetch(ES + p, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(30000) })
    const text = await res.text()
    let json = null
    try { json = JSON.parse(text) } catch (_) { /* 保留原文 */ }
    return { status: res.status, json, text }
  } catch (e) {
    return { status: 0, json: null, text: String(e.message || e) }
  }
}

async function sql(text, params = []) {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user, password: DB.password, database: DB.name })
  await c.connect()
  try { return (await c.query(text, params)).rows } finally { await c.end() }
}

function dockerInspect(fmt, name) {
  try { return execSync(`docker inspect -f "${fmt}" ${name}`, { encoding: 'utf8' }).trim() } catch (e) { return '' }
}
function docker(cmd) {
  try { execSync(`docker ${cmd}`, { encoding: 'utf8', timeout: 60000 }); return true } catch (e) { return false }
}

async function embed(text) {
  const headers = { 'Content-Type': 'application/json' }
  if (EMB.api_key) headers.Authorization = 'Bearer ' + EMB.api_key
  const res = await fetch(EMB_URL, {
    method: 'POST', headers,
    body: JSON.stringify({ model: EMB.model || 'BAAI/bge-small-zh-v1.5', input: [text] }),
    signal: AbortSignal.timeout(60000),
  })
  const json = await res.json()
  return json.data[0].embedding
}

async function ragSearch(question, topK, token) {
  const r = await req(`/knowledge/rag/search?question=${encodeURIComponent(question)}&topK=${topK}`, { token })
  return { raw: r, hits: Array.isArray(r?.data) ? r.data : [] }
}

async function esCount(query) {
  const r = await es('POST', `/${READ}/_count`, { query })
  return r.json?.count
}

;(async () => {
  // ---------- 1. 前置：容器、索引映射 ----------
  check('容器 medical-qa-es / medical-qa-kibana / medical-qa-knowledge-service 均 healthy',
    dockerInspect('{{.State.Health.Status}}', 'medical-qa-es') === 'healthy'
    && dockerInspect('{{.State.Health.Status}}', 'medical-qa-kibana') === 'healthy'
    && dockerInspect('{{.State.Health.Status}}', 'medical-qa-knowledge-service') === 'healthy',
    `es=${dockerInspect('{{.State.Health.Status}}', 'medical-qa-es')} kb=${dockerInspect('{{.State.Health.Status}}', 'medical-qa-kibana')} knowledge=${dockerInspect('{{.State.Health.Status}}', 'medical-qa-knowledge-service')}`)

  const map = await es('GET', `/${READ}/_mapping`)
  const idxName = Object.keys(map.json || {})[0] || 'medical_chunk_v1'
  const props = map.json?.[idxName]?.mappings?.properties || {}
  check('索引 mapping 含 content_hash（补偿比对）且 embedding=dense_vector(512, cosine)',
    props.content_hash?.type === 'keyword' && props.embedding?.dims === 512 && props.embedding?.similarity === 'cosine',
    `index=${idxName}`)

  const pgEligible = Number((await sql(
    'SELECT count(*)::int AS cnt FROM v_rag_eligible_chunks c JOIN medical_chunk mc ON mc.id=c.chunk_id WHERE mc.embedding IS NOT NULL'))[0].cnt)
  const esTotal = await esCount({ match_all: {} })
  check('ES 索引条数与 PG 合规切片一致（无样例残留）', esTotal === pgEligible, `ES=${esTotal} PG=${pgEligible}`)

  // ---------- 2. 登录 + 同步状态 ----------
  const login = await req('/auth/login', { method: 'POST', body: { username: ADMIN.username, password: ADMIN.password } })
  const token = login?.data?.token || ''
  check('管理员经网关登录成功', login?.code === 200 && token.length >= 16, `code=${login?.code}`)

  const status = await req('/knowledge/rag/es/sync-status', { token })
  check('sync-status：retriever=es 且索引同步开关开启',
    status?.code === 200 && status.data?.retriever === 'es' && status.data?.syncEnabled === true,
    JSON.stringify({ retriever: status.data?.retriever, syncEnabled: status.data?.syncEnabled, cron: status.data?.compensateCron }))

  // ---------- 3. ES 双路召回与分数归一 ----------
  const Q_SEM = '高血压患者每天盐摄入量应该控制在多少'
  const sem = await ragSearch(Q_SEM, 3, token)
  check('语义题召回成功且 retriever=es', sem.raw?.code === 200 && sem.hits.length >= 1 && sem.hits.every((h) => h.retriever === 'es'),
    `hits=${sem.hits.length}`)
  check('语义题命中含「盐」的片段（限盐相关知识），Top3 打分明细正常',
    sem.hits.some((h) => String(h.contentPreview || '').includes('盐')) && sem.hits.every((h) => h.score > 0 && h.score <= 1),
    sem.hits.map((h) => `${h.chunkId}:${h.score}(${h.lexicalScore}/${h.vectorScore})`).join(' | ').slice(0, 240))
  check('分数均归一到 [0,1]（lexical 批内最大归一 / vector 由 (1+cos)/2 还原）',
    sem.hits.every((h) => h.lexicalScore >= 0 && h.lexicalScore <= 1 && h.vectorScore >= 0 && h.vectorScore <= 1))

  const kw1 = await ragSearch('二甲双胍 肾功能', 3, token)
  check('关键词题「二甲双胍 肾功能」命中（IK 词典 + BM25 生效）', kw1.raw?.code === 200 && kw1.hits.length >= 1,
    `hits=${kw1.hits.length} top=${kw1.hits[0]?.chunkId || '-'}`)
  const kw2 = await ragSearch('司美格鲁肽', 3, token)
  check('关键词题「司美格鲁肽」命中', kw2.raw?.code === 200 && kw2.hits.length >= 1,
    `hits=${kw2.hits.length} top=${kw2.hits[0]?.chunkId || '-'}`)

  // ---------- 4. 端到端问答（mini → Dubbo → knowledge EsRetriever） ----------
  const chat = await req('/ai/chat', { method: 'POST', body: { question: '高血压患者每天盐摄入量应该控制在多少' } })
  const refs = chat?.data?.references || []
  check('端到端 /ai/chat 返回 answer 且 refs≥1（引用来自回查后的 PG 切片）',
    chat?.code === 200 && !!chat?.data?.answer && refs.length >= 1 && refs.some((r) => /^\d+$/.test(String(r.chunkId || ''))),
    `refs=${refs.length} provider=${chat?.data?.provider || '-'} top=${refs[0]?.chunkId || '-'}`)

  // ---------- 5. 合规回查闸门：ES 有副本但 PG 白名单不存在 → 必须丢弃 ----------
  const fakeNum = '900000000000000001'
  const fakeSample = 'sample-verify-rag-001'
  const fakeContent = '高血压患者每日食盐摄入量应严格限制，本条为仅存在于 ES 的测试副本，不应被召回。'
  const dirVec = await embed(Q_SEM)
  const fakeDocs = [
    { chunk_id: fakeNum, document_id: '900000000000000001', chunk_title: 'ES 测试副本', content: fakeContent, review_status: 'APPROVED', status: 'PUBLISHED', embedding: dirVec },
    { chunk_id: fakeSample, document_id: 'sample', chunk_title: '样例副本', content: fakeContent, review_status: 'APPROVED', status: 'PUBLISHED', embedding: dirVec },
  ]
  const ndjson = fakeDocs.map((d) => JSON.stringify({ index: { _index: WRITE, _id: d.chunk_id } }) + '\n' + JSON.stringify(d)).join('\n') + '\n'
  const fakeBulk = await fetch(`${ES}/${WRITE}/_bulk?pipeline=medical_chunk_pipeline&refresh=wait_for`, {
    method: 'POST', headers: { 'Content-Type': 'application/x-ndjson' }, body: ndjson,
  })
  check('合规测试：向 ES 直接写入 2 条仅存在于 ES 的副本（数字 ID + sample 样例）', fakeBulk.ok, `HTTP ${fakeBulk.status}`)

  const knnDirect = await es('POST', `/${READ}/_search`, {
    size: 5, _source: ['chunk_id'],
    knn: {
      field: 'embedding', query_vector: dirVec, k: 5, num_candidates: 50,
      filter: { bool: { must: [{ term: { review_status: 'APPROVED' } }, { term: { status: 'PUBLISHED' } }] } },
    },
  })
  const knnIds = (knnDirect.json?.hits?.hits || []).map((h) => h._id)
  check('合规测试：假副本已进入 ES 召回结果（kNN 命中）', knnIds.includes(fakeNum), knnIds.slice(0, 5).join(','))

  const guarded = await ragSearch(Q_SEM, 10, token)
  check('合规回查：数字假副本被 v_rag_eligible_chunks 回查丢弃（不进入问答上下文）',
    !guarded.hits.some((h) => h.chunkId === fakeNum),
    `hits=${guarded.hits.map((h) => h.chunkId).join(',')}`)
  check('合规回查：sample-* 非 PG 切片被丢弃', !guarded.hits.some((h) => h.chunkId === fakeSample))

  await es('POST', `/${WRITE}/_delete_by_query?refresh=true`, { query: { terms: { chunk_id: [fakeNum, fakeSample] } } })
  check('合规测试数据已清理', (await esCount({ terms: { chunk_id: [fakeNum, fakeSample] } })) === 0)

  // ---------- 6. 事件驱动同步：发布 → ES 可见；下线 → ES 删除 ----------
  const stamp = Date.now()
  const marker = `ES召回同步验证词${stamp}`
  const content = `高血压健康科普（ES 召回索引同步验收）。\n${marker}\n`
    + '高血压患者应坚持低盐饮食并规律监测血压，遵医嘱长期规范用药，避免自行停药或调整剂量。\n'.repeat(45)
  const tree = await req('/knowledge/category/tree', { token })
  const categoryId = tree?.data?.[0]?.id
  const fd = new FormData()
  fd.append('file', new Blob([content], { type: 'text/plain' }), `es-rag-verify-${stamp}.txt`)
  fd.append('title', 'ES 召回索引同步验收文档')
  fd.append('categoryId', categoryId)
  fd.append('source', 'ES 同步验收')
  fd.append('publisher', '医疗知识库运维')
  fd.append('version', 'v1.0')
  fd.append('effectiveDate', '2026-01-01')
  fd.append('expireDate', '2028-12-31')
  const up = await req('/knowledge/document/upload', { method: 'POST', token, form: fd })
  const docId = up?.data?.documentId
  const taskId = up?.data?.parseTaskId
  check('同步测试：上传文档成功', up?.code === 200 && !!docId && !!taskId, `docId=${docId} code=${up?.code} msg=${up?.message || ''}`)

  let task = null
  for (let i = 0; i < 40; i++) {
    task = (await req('/knowledge/parse/task/' + taskId, { token }))?.data
    if (task?.status === 'PARSED' || task?.status === 'FAILED') break
    await sleep(500)
  }
  check('同步测试：异步解析 PARSED', task?.status === 'PARSED' && task.chunkCount > 0, `status=${task?.status} chunks=${task?.chunkCount}`)

  const rev = await req(`/knowledge/document/${docId}/review`, { method: 'POST', token, body: { result: 'APPROVED', opinion: 'ES 同步验收' } })
  const pub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
  check('同步测试：审核通过并发布（进入白名单）', rev?.code === 200 && pub?.code === 200 && pub.data?.eligibleChunkCount > 0,
    `chunks=${pub?.data?.eligibleChunkCount}`)

  const backfill = await req('/knowledge/vectorization/backfill', { method: 'POST', token, body: {} })
  check('同步测试：向量回填覆盖新切片（backfill 成功）', backfill?.code === 200 && backfill.data?.indexed >= 1,
    `indexed=${backfill?.data?.indexed} failed=${backfill?.data?.failed}`)

  let esDocCount = 0
  for (let i = 0; i < 24; i++) {
    esDocCount = (await esCount({ term: { document_id: String(docId) } })) || 0
    if (esDocCount > 0) break
    await sleep(500)
  }
  check('事件同步：发布 + 向量回填后 ES 自动出现该文档切片（afterCommit 事件，无需手工导入）', esDocCount > 0, `esChunks=${esDocCount}`)

  const off = await req(`/knowledge/document/${docId}/offline`, { method: 'POST', token, body: { reason: 'ES 同步验收下线' } })
  let esDocAfterOffline = -1
  for (let i = 0; i < 24; i++) {
    esDocAfterOffline = (await esCount({ term: { document_id: String(docId) } })) || 0
    if (esDocAfterOffline === 0) break
    await sleep(500)
  }
  check('事件同步：下线后 ES 副本自动删除', off?.code === 200 && esDocAfterOffline === 0, `esChunks=${esDocAfterOffline}`)

  const del = await req(`/knowledge/document/${docId}`, { method: 'DELETE', token })
  if (del?.code !== 200) {
    await sql('DELETE FROM medical_document WHERE id=$1', [docId])
  }
  check('同步测试文档已清理', (await sql('SELECT 1 FROM medical_document WHERE id=$1', [docId])).length === 0)

  // ---------- 7. 定时补偿（手动触发）：修复缺失 + 清理多余 ----------
  const victimRow = (await sql(
    'SELECT c.chunk_id::text AS chunk_id FROM v_rag_eligible_chunks c JOIN medical_chunk mc ON mc.id=c.chunk_id ' +
    'WHERE mc.embedding IS NOT NULL ORDER BY c.chunk_id LIMIT 1'))[0]
  const victim = victimRow?.chunk_id
  await es('POST', `/${WRITE}/_delete_by_query?refresh=true`, { query: { term: { chunk_id: victim } } })
  check('补偿测试：人为删除 ES 中一条真实切片（模拟漏写/漂移）', (await esCount({ term: { chunk_id: victim } })) === 0, `victim=${victim}`)

  const fakeExtra = '900000000000000002'
  await es('POST', `/${WRITE}/_doc/${fakeExtra}?refresh=true`, {
    chunk_id: fakeExtra, document_id: '900000000000000002', content: '补偿清理测试的多余副本', review_status: 'APPROVED', status: 'PUBLISHED',
  })

  let comp = await req('/knowledge/rag/es/compensate', { method: 'POST', token, body: {} })
  if (comp?.code !== 200) {
    await sleep(1500)
    comp = await req('/knowledge/rag/es/compensate', { method: 'POST', token, body: {} })
  }
  check('补偿：补写缺失切片（lastUpserted≥1）并删除多余数字副本（lastDeleted≥1）',
    comp?.code === 200 && comp.data?.lastUpserted >= 1 && comp.data?.lastDeleted >= 1,
    `upserted=${comp?.data?.lastUpserted} deleted=${comp?.data?.lastDeleted} ${comp?.data?.lastDurationMs}ms`)
  check('补偿后缺失切片已恢复、多余副本已清除',
    (await esCount({ term: { chunk_id: victim } })) === 1 && (await esCount({ term: { chunk_id: fakeExtra } })) === 0)

  const comp2 = await req('/knowledge/rag/es/compensate', { method: 'POST', token, body: {} })
  check('再次补偿为幂等空操作（0 补写 / 0 删除）',
    comp2?.code === 200 && comp2.data?.lastUpserted === 0 && comp2.data?.lastDeleted === 0,
    `upserted=${comp2?.data?.lastUpserted} deleted=${comp2?.data?.lastDeleted}`)

  // ---------- 8. 延迟采样（es 模式，10 次） ----------
  const latencies = []
  for (let i = 0; i < 10; i++) {
    const t0 = Date.now()
    await ragSearch(Q_SEM, 3, token)
    latencies.push(Date.now() - t0)
  }
  latencies.sort((a, b) => a - b)
  const p50 = latencies[Math.floor(latencies.length / 2)]
  const p95 = latencies[Math.min(latencies.length - 1, Math.floor(latencies.length * 0.95))]
  check('ES 召回延迟（10 次采样，经网关调试接口）P50<1000ms', p50 < 1000, `P50=${p50}ms P95=${p95}ms min=${latencies[0]} max=${latencies[latencies.length - 1]}`)

  // ---------- 9. 降级：停止 ES → 自动回退 pgvector；重启后恢复 ----------
  docker('stop medical-qa-es')
  await sleep(2000)
  const down = await ragSearch(Q_SEM, 3, token)
  check('降级：ES 停止后问答仍可召回（两路失败自动回退 pgvector）', down.raw?.code === 200 && down.hits.length >= 1,
    `hits=${down.hits.length} ids=${down.hits.map((h) => h.chunkId).slice(0, 3).join(',')}`)

  docker('start medical-qa-es')
  let esReady = false
  for (let i = 0; i < 60; i++) {
    const h = await es('GET', '/_cluster/health')
    if (h.status === 200 && ['green', 'yellow'].includes(h.json?.status)) { esReady = true; break }
    await sleep(1500)
  }
  check('降级恢复：ES 重启后集群恢复健康', esReady)

  const backUp = await ragSearch(Q_SEM, 3, token)
  check('降级恢复：ES 重启后恢复 es 召回且结果正常', backUp.raw?.code === 200 && backUp.hits.length >= 1 && backUp.hits.every((h) => h.retriever === 'es'),
    `hits=${backUp.hits.length} top=${backUp.hits[0]?.chunkId}:${backUp.hits[0]?.score}`)

  const finalCount = await esCount({ match_all: {} })
  check('ES 重启后索引数据保持（条数与 PG 一致）', finalCount === pgEligible, `ES=${finalCount} PG=${pgEligible}`)

  console.log(`\n[verify-es-rag] 汇总: PASS=${pass} FAIL=${fail}`)
  process.exit(fail ? 1 : 0)
})().catch((e) => {
  console.error('verify-es-rag 执行异常:', e)
  // 尽量避免把 ES 留在停止状态
  try { execSync('docker start medical-qa-es', { stdio: 'ignore' }) } catch (_) { /* ignore */ }
  process.exit(1)
})
