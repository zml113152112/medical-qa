/**
 * 向全新 Docker 数据卷导入 3 篇联调样例知识文档（幂等）。
 * 运行：node D:/medical-qa/scripts/seed-docker-knowledge.js
 * 上传 -> 等待异步解析完成 -> 审核 APPROVED -> 发布 -> 全量向量化回填。
 */
const fs = require('fs')
const path = require('path')
const { Client } = require('pg')

const ROOT = path.resolve(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'))
const DB = CFG.database
const API_PORT = Number(process.env.API_PORT || CFG.ports.gateway || 8088)
const BASE = `http://127.0.0.1:${API_PORT}/api/v1`
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function sql(text) {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user,
                         password: DB.password, database: DB.name })
  await c.connect()
  try { return (await c.query(text)).rows } finally { await c.end() }
}
async function req(p, { method = 'GET', token, body, form } = {}) {
  const headers = { ...(token ? { Authorization: 'Bearer ' + token } : {}) }
  if (body) headers['Content-Type'] = 'application/json'
  const res = await fetch(BASE + p, { method, headers, body: form || (body ? JSON.stringify(body) : undefined) })
  return res.json()
}

const DOCS = [
  { file: 'sample-knowledge-v2.txt', title: '高血压健康管理科普手册', source: '健康科普联调资料', publisher: '医疗知识库运营' },
  { file: 'phase3-semantic-knowledge.txt', title: '糖尿病饮食与血糖监测指南', source: '语义检索联调资料', publisher: '医疗知识库运营' },
  { file: 'phase3-knowledge.txt', title: '常见呼吸道疾病预防常识', source: 'RAG 检索联调资料', publisher: '医疗知识库运营' },
]

;(async () => {
  let login = null
  for (let i = 0; i < 12; i++) {
    login = await req('/auth/login', {
      method: 'POST', body: { username: CFG.admin.username, password: CFG.admin.password },
    })
    if (login.code === 200) break
    await sleep(500)
  }
  if (login?.code !== 200) throw new Error('管理员登录失败: ' + JSON.stringify(login))
  const token = login.data.token

  const existing = await sql('SELECT count(*)::int n FROM medical_document')
  if (existing[0].n >= 3) {
    console.log(`已有 ${existing[0].n} 篇文档，跳过样例导入。`)
    return
  }
  const tree = await req('/knowledge/category/tree', { token })
  const categories = tree.data || []
  if (!categories.length) throw new Error('知识分类为空，请先执行 SQL 初始化')

  for (let i = 0; i < DOCS.length; i++) {
    const d = DOCS[i]
    const buf = fs.readFileSync(path.join(__dirname, d.file))
    const fd = new FormData()
    fd.append('file', new Blob([buf], { type: 'text/plain' }), d.file)
    fd.append('title', d.title)
    fd.append('categoryId', categories[i % categories.length].id)
    fd.append('source', d.source)
    fd.append('publisher', d.publisher)
    fd.append('version', 'v1.0')
    fd.append('effectiveDate', '2026-01-01')
    fd.append('expireDate', '2028-12-31')
    const up = await req('/knowledge/document/upload', { method: 'POST', token, form: fd })
    if (up.code !== 200) throw new Error(`上传 ${d.file} 失败: ${JSON.stringify(up)}`)
    const docId = up.data.documentId, taskId = up.data.parseTaskId
    let task = null
    for (let k = 0; k < 60; k++) {
      task = (await req('/knowledge/parse/task/' + taskId, { token })).data
      if (task?.status === 'PARSED' || task?.status === 'FAILED') break
      await sleep(500)
    }
    if (task?.status !== 'PARSED') throw new Error(`解析 ${d.file} 未成功: ${JSON.stringify(task)}`)
    const rev = await req(`/knowledge/document/${docId}/review`, {
      method: 'POST', token, body: { result: 'APPROVED', opinion: '样例知识库初始化' },
    })
    if (rev.code !== 200) throw new Error(`审核 ${d.title} 失败: ${JSON.stringify(rev)}`)
    const pub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
    if (pub.code !== 200) throw new Error(`发布 ${d.title} 失败: ${JSON.stringify(pub)}`)
    console.log(`导入并发布: ${d.title} (chunks=${task.chunkCount}, eligible=${pub.data?.eligibleChunkCount})`)
  }

  const idx = await req('/knowledge/vectorization/reindex', { method: 'POST', token, body: { limit: 1000 } })
  console.log('向量化回填:', JSON.stringify(idx.data))
  if (idx.code !== 200 || idx.data?.failed > 0) throw new Error('向量化回填存在失败')
  const stats = (await sql(`select (select count(*) from medical_document) docs,
    (select count(*) from medical_document where status='PUBLISHED') published,
    (select count(*) from medical_chunk) chunks,
    (select count(*) from medical_chunk where embedding_status='INDEXED') indexed,
    (select count(*) from v_rag_eligible_chunks) eligible`))[0]
  console.log('知识库统计:', JSON.stringify(stats))
})().catch((e) => { console.error('ERROR:', e.message); process.exit(1) })
