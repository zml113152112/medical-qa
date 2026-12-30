/**
 * 将权威公开医学资料导入 RAG 知识库（幂等，按标题去重）。
 * 运行：node D:/medical-qa/scripts/import-authoritative-knowledge.js
 * 流程：管理员登录 -> 读取分类树 -> 上传 -> 等待异步解析 -> 审核 APPROVED -> 发布 -> 向量化回填
 */
const fs = require('fs')
const path = require('path')
const { Client } = require('pg')

const ROOT = path.resolve(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'))
const DB = CFG.database
const API_PORT = Number(process.env.API_PORT || CFG.ports.gateway || 8088)
const BASE = `http://127.0.0.1:${API_PORT}/api/v1`
const DIR = path.join(ROOT, 'data', 'knowledge', 'authoritative')
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

// 文件 -> 分类编码映射
const CATEGORY_BY_FILE = {
  '01-高血压防治宣传要点.txt': 'DISEASE_CARDIO',
  '02-脑卒中防治宣传要点.txt': 'DISEASE_NEURO',
  '03-糖尿病防治宣传要点.txt': 'DISEASE_ENDOCRINE',
  '04-中国公民健康素养66条2024.txt': 'ARTICLE',
  '05-脑血管病防治指南2024公众要点.txt': 'DISEASE_NEURO',
  '06-时令节气与健康专家问答.txt': 'ARTICLE',
  '07-中国流感疫苗预防接种技术指南2025-2026要点.txt': 'DISEASE_RESPIRATORY',
  '08-中国居民膳食指南2022八准则.txt': 'ARTICLE',
}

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

function meta(text, key) {
  const m = text.match(new RegExp('^' + key + '：(.+)$', 'm'))
  return m ? m[1].trim() : ''
}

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

  const tree = await req('/knowledge/category/tree', { token })
  const categories = tree.data || []
  const byCode = new Map()
  for (const c of categories) {
    byCode.set(c.categoryCode, c.id)
    for (const ch of c.children || []) byCode.set(ch.categoryCode, ch.id)
  }

  const existingRows = await sql('SELECT title FROM medical_document')
  const existing = new Set(existingRows.map((r) => r.title))

  const files = fs.readdirSync(DIR).filter((f) => f.endsWith('.txt')).sort()
  let imported = 0, skipped = 0

  for (const file of files) {
    const buf = fs.readFileSync(path.join(DIR, file))
    const text = buf.toString('utf8')
    const title = meta(text, '标题') || path.basename(file, '.txt')
    const source = meta(text, '来源机构') || '公开权威资料'
    const code = CATEGORY_BY_FILE[file] || 'ARTICLE'
    const categoryId = byCode.get(code)
    if (!categoryId) throw new Error(`分类编码未找到: ${code}`)

    if (existing.has(title)) {
      console.log(`跳过已存在: ${title}`)
      skipped++
      continue
    }

    const fd = new FormData()
    fd.append('file', new Blob([buf], { type: 'text/plain' }), file)
    fd.append('title', title)
    fd.append('categoryId', categoryId)
    fd.append('source', source)
    fd.append('publisher', source)
    fd.append('version', 'v1.0')
    fd.append('effectiveDate', '2026-01-01')
    fd.append('expireDate', '2028-12-31')

    const up = await req('/knowledge/document/upload', { method: 'POST', token, form: fd })
    if (up.code !== 200) throw new Error(`上传 ${file} 失败: ${JSON.stringify(up)}`)
    const docId = up.data.documentId, taskId = up.data.parseTaskId

    let task = null
    for (let k = 0; k < 60; k++) {
      task = (await req('/knowledge/parse/task/' + taskId, { token })).data
      if (task?.status === 'PARSED' || task?.status === 'FAILED') break
      await sleep(500)
    }
    if (task?.status !== 'PARSED') throw new Error(`解析 ${file} 未成功: ${JSON.stringify(task)}`)

    const rev = await req(`/knowledge/document/${docId}/review`, {
      method: 'POST', token, body: { result: 'APPROVED', opinion: '权威公开资料入库' },
    })
    if (rev.code !== 200) throw new Error(`审核 ${title} 失败: ${JSON.stringify(rev)}`)

    const pub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
    if (pub.code !== 200) throw new Error(`发布 ${title} 失败: ${JSON.stringify(pub)}`)
    console.log(`导入并发布: ${title} (分类=${code}, 切片=${task.chunkCount}, 可检索=${pub.data?.eligibleChunkCount})`)
    imported++
  }

  const idx = await req('/knowledge/vectorization/reindex', { method: 'POST', token, body: { limit: 2000 } })
  console.log('向量化回填:', JSON.stringify(idx.data))
  if (idx.code !== 200 || idx.data?.failed > 0) throw new Error('向量化回填存在失败')

  const stats = (await sql(`select (select count(*) from medical_document) docs,
    (select count(*) from medical_document where status='PUBLISHED') published,
    (select count(*) from medical_chunk) chunks,
    (select count(*) from medical_chunk where embedding_status='INDEXED') indexed,
    (select count(*) from v_rag_eligible_chunks) eligible`))[0]
  console.log(`完成: 新增 ${imported} 篇, 跳过 ${skipped} 篇`)
  console.log('知识库统计:', JSON.stringify(stats))
})().catch((e) => { console.error('ERROR:', e.message); process.exit(1) })
