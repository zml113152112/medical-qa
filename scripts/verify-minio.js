// MinIO 对象存储接入全链路验收（健康检查 / 桶与对象 / 真实上传 / 从 MinIO 读取解析 / RAG 发布）
const fs = require('fs')
const path = require('path')
const crypto = require('crypto')
const { Client } = require('pg')

const ROOT = path.resolve(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'))
const DB = CFG.database
const MINIO = CFG.minio
const ADMIN = CFG.admin
const API_PORT = Number(process.env.API_PORT || CFG.ports.gateway || 8088)
const BASE = `http://127.0.0.1:${API_PORT}/api/v1`
let pass = 0, fail = 0

function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
async function req(p, { method = 'GET', token, body, form } = {}) {
  const headers = { ...(token ? { Authorization: 'Bearer ' + token } : {}) }
  if (body) headers['Content-Type'] = 'application/json'
  const res = await fetch(BASE + p, { method, headers, body: form || (body ? JSON.stringify(body) : undefined) })
  return res.json()
}
async function sql(text, params = []) {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user,
                         password: DB.password, database: DB.name })
  await c.connect()
  try { return (await c.query(text, params)).rows } finally { await c.end() }
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

// AWS SigV4 HEAD，用于直接校验对象确实落在 MinIO 中
function headObject(key) {
  const url = new URL(MINIO.endpoint)
  const host = url.host
  const now = new Date()
  const amzdate = now.toISOString().replace(/[-:]/g, '').replace(/\.\d{3}/, '')
  const datestamp = amzdate.slice(0, 8)
  const payloadHash = crypto.createHash('sha256').update('').digest('hex')
  const objPath = '/' + MINIO.bucket + '/' + key
  const canonicalHeaders = `host:${host}\nx-amz-content-sha256:${payloadHash}\nx-amz-date:${amzdate}\n`
  const signedHeaders = 'host;x-amz-content-sha256;x-amz-date'
  const canonicalRequest = ['HEAD', objPath, '', canonicalHeaders, signedHeaders, payloadHash].join('\n')
  const scope = `${datestamp}/${MINIO.region}/s3/aws4_request`
  const stringToSign = ['AWS4-HMAC-SHA256', amzdate, scope,
    crypto.createHash('sha256').update(canonicalRequest).digest('hex')].join('\n')
  const hmac = (k, m) => crypto.createHmac('sha256', k).update(m).digest()
  let k = hmac('AWS4' + MINIO.secret_key, datestamp)
  k = hmac(k, MINIO.region); k = hmac(k, 's3'); k = hmac(k, 'aws4_request')
  const sig = crypto.createHmac('sha256', k).update(stringToSign).digest('hex')
  return fetch(MINIO.endpoint + objPath, {
    method: 'HEAD',
    headers: {
      Host: host,
      'x-amz-content-sha256': payloadHash,
      'x-amz-date': amzdate,
      Authorization: `AWS4-HMAC-SHA256 Credential=${MINIO.access_key}/${scope}, SignedHeaders=${signedHeaders}, Signature=${sig}`,
    },
  })
}

;(async () => {
  // 1. MinIO 服务与桶
  const live = await fetch(MINIO.endpoint + '/minio/health/live')
  check('01 MinIO 服务存活 (/minio/health/live)', live.status === 200, 'status=' + live.status)
  let login = null
  for (let i = 0; i < 12; i++) {
    login = await req('/auth/login', {
      method: 'POST', body: { username: ADMIN.username, password: ADMIN.password },
    })
    if (login.code === 200) break
    await sleep(500)
  }
  check('02 管理后台登录成功', login?.code === 200 && !!login.data?.token,
    'code=' + login?.code + ',msg=' + login?.message)
  const token = login.data.token

  // 2. 存量文件已迁移
  const rows = await sql("SELECT id, storage_path, storage_type FROM medical_document_file ORDER BY id")
  check('03 存量知识文件均已迁移至 MinIO（或表为空）',
    rows.every((r) => r.storage_path.startsWith('minio://') && r.storage_type === 'MINIO'),
    `files=${rows.length}, minio=${rows.filter((r) => r.storage_path.startsWith('minio://')).length}`)

  // 3. 上传全新文档，走真实 MinIO 写入 + 读取解析
  const stamp = new Date().toISOString()
  const marker = `MinIO对象存储联调标记-${stamp}`
  const content = `高血压健康科普（MinIO 存储验收）。\n${marker}\n` +
    '高血压患者应定期监测血压、限制钠盐摄入，并遵医嘱规律用药。' +
    '若出现剧烈头痛、胸闷或肢体麻木等紧急症状，请立即就医。\n'.repeat(30)
  const tree = await req('/knowledge/category/tree', { token })
  const categoryId = tree.data?.[0]?.id
  check('04 获取知识分类成功', !!categoryId)
  const fd = new FormData()
  fd.append('file', new Blob([content], { type: 'text/plain' }), 'minio-verify.txt')
  fd.append('title', 'MinIO 对象存储联调文档')
  fd.append('categoryId', categoryId)
  fd.append('source', 'MinIO 联调')
  fd.append('publisher', '医疗知识库运维')
  fd.append('version', 'v1.0')
  fd.append('effectiveDate', '2026-01-01')
  fd.append('expireDate', '2028-12-31')
  const up = await req('/knowledge/document/upload', { method: 'POST', token, form: fd })
  check('05 文档上传成功并返回 parseTaskId', up.code === 200 && !!up.data?.parseTaskId,
    'code=' + up.code + ',msg=' + up.message)
  const docId = up.data?.documentId, taskId = up.data?.parseTaskId

  const frows = await sql('SELECT storage_path, storage_type, file_size FROM medical_document_file WHERE document_id=$1', [docId])
  const sp = frows[0]?.storage_path || ''
  check('06 新文件 storage_path 指向 MinIO 且 storage_type=MINIO',
    sp.startsWith('minio://' + MINIO.bucket + '/') && frows[0]?.storage_type === 'MINIO', sp)
  const key = sp.startsWith('minio://') ? sp.slice(('minio://' + MINIO.bucket + '/').length) : ''
  const head = key ? await headObject(key) : { status: 404 }
  check('07 通过 S3 API 可在 MinIO 中读取对象', head.status === 200,
    `key=${key}, status=${head.status}, size=${head.headers.get('content-length')}`)

  let task = null
  for (let i = 0; i < 40; i++) {
    task = (await req('/knowledge/parse/task/' + taskId, { token })).data
    if (task?.status === 'PARSED' || task?.status === 'FAILED') break
    await sleep(500)
  }
  check('08 异步解析 PARSED（证明后端成功从 MinIO 读回原文）',
    task?.status === 'PARSED' && task.chunkCount > 0,
    'status=' + task?.status + ',chunks=' + task?.chunkCount)
  const chunks = await sql('SELECT content FROM medical_chunk WHERE document_id=$1', [docId])
  check('09 切片正文包含上传的唯一标记',
    chunks.some((c) => c.content.includes(marker)), 'chunks=' + chunks.length)

  const rev = await req(`/knowledge/document/${docId}/review`, {
    method: 'POST', token, body: { result: 'APPROVED', opinion: 'MinIO 联调' },
  })
  check('10 审核通过', rev.code === 200)
  const pub = await req(`/knowledge/document/${docId}/publish`, { method: 'POST', token, body: {} })
  check('11 发布成功并进入 RAG 白名单', pub.code === 200 && pub.data?.eligibleChunkCount > 0)
  const idx = await req('/knowledge/vectorization/reindex', { method: 'POST', token, body: { limit: 1000 } })
  check('12 向量化回填成功（MinIO 文档可被 RAG 检索）',
    idx.code === 200 && idx.data.failed === 0,
    'indexed=' + idx.data?.indexed + ',failed=' + idx.data?.failed)

  // 清理测试文档（级联删除切片/文件记录/版本），MinIO 中按内容哈希去重的对象保留无副作用
  await sql('DELETE FROM medical_document WHERE id=$1', [docId])
  check('13 测试文档已清理', (await sql('SELECT 1 FROM medical_document WHERE id=$1', [docId])).length === 0)

  console.log(`\nRESULT: ${pass} PASS / ${fail} FAIL`)
  process.exit(fail ? 1 : 0)
})().catch((e) => { console.error('ERROR:', e.message); process.exit(1) })
