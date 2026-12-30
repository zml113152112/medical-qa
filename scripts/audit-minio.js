// MinIO 内容盘点：枚举桶内全部对象（S3 ListObjectsV2），并与数据库引用关系核对
// 用法：node scripts/audit-minio.js [--dump]
//   --dump  额外打印每个对象的完整 key
const fs = require('fs')
const path = require('path')
const crypto = require('crypto')
const { Client } = require('pg')

const ROOT = path.resolve(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'))
const MINIO = CFG.minio
const DB = CFG.database
const DUMP = process.argv.includes('--dump')
const PREVIEW = process.argv.includes('--preview')

function rfc3986(str) {
  return encodeURIComponent(str).replace(/[!'()*]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase())
}

async function signedRequest(method, objPath, query = {}) {
  const url = new URL(MINIO.endpoint)
  const host = url.host
  const now = new Date()
  const amzdate = now.toISOString().replace(/[-:]/g, '').replace(/\.\d{3}/, '')
  const datestamp = amzdate.slice(0, 8)
  const payloadHash = crypto.createHash('sha256').update('').digest('hex')
  const pairs = Object.keys(query).filter((k) => query[k] !== undefined && query[k] !== null)
    .sort().map((k) => `${rfc3986(k)}=${rfc3986(String(query[k]))}`)
  const canonicalQuery = pairs.join('&')
  const canonicalHeaders = `host:${host}\nx-amz-content-sha256:${payloadHash}\nx-amz-date:${amzdate}\n`
  const signedHeaders = 'host;x-amz-content-sha256;x-amz-date'
  const canonicalRequest = [method, objPath, canonicalQuery, canonicalHeaders, signedHeaders, payloadHash].join('\n')
  const scope = `${datestamp}/${MINIO.region}/s3/aws4_request`
  const stringToSign = ['AWS4-HMAC-SHA256', amzdate, scope,
    crypto.createHash('sha256').update(canonicalRequest).digest('hex')].join('\n')
  const hmac = (k, m) => crypto.createHmac('sha256', k).update(m).digest()
  let k = hmac('AWS4' + MINIO.secret_key, datestamp)
  k = hmac(k, MINIO.region); k = hmac(k, 's3'); k = hmac(k, 'aws4_request')
  const sig = crypto.createHmac('sha256', k).update(stringToSign).digest('hex')
  const res = await fetch(MINIO.endpoint + objPath + (canonicalQuery ? '?' + canonicalQuery : ''), {
    method,
    headers: {
      Host: host,
      'x-amz-content-sha256': payloadHash,
      'x-amz-date': amzdate,
      Authorization: `AWS4-HMAC-SHA256 Credential=${MINIO.access_key}/${scope}, SignedHeaders=${signedHeaders}, Signature=${sig}`,
    },
  })
  const text = await res.text()
  return { status: res.status, text }
}

function pick(xml, tag) {
  const m = xml.match(new RegExp(`<${tag}>([\\s\\S]*?)</${tag}>`))
  return m ? m[1] : ''
}
function pickAll(xml, tag) {
  const out = []
  const re = new RegExp(`<${tag}>([\\s\\S]*?)</${tag}>`, 'g')
  let m
  while ((m = re.exec(xml))) out.push(m[1])
  return out
}

async function listAll(bucket, prefix) {
  const items = []
  let token = null
  for (let i = 0; i < 200; i++) {
    const q = { 'list-type': '2', 'max-keys': 1000 }
    if (prefix) q.prefix = prefix
    if (token) q['continuation-token'] = token
    const r = await signedRequest('GET', '/' + bucket, q)
    if (r.status !== 200) throw new Error(`ListObjectsV2 ${bucket} failed: status=${r.status} ${r.text.slice(0, 200)}`)
    for (const c of pickAll(r.text, 'Contents')) {
      items.push({
        key: pick(c, 'Key').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>'),
        size: Number(pick(c, 'Size') || 0),
        lastModified: pick(c, 'LastModified'),
        etag: pick(c, 'ETag').replace(/&quot;/g, '"'),
      })
    }
    if (pick(r.text, 'IsTruncated') !== 'true') break
    token = pick(r.text, 'NextContinuationToken')
    if (!token) break
  }
  return items
}

async function sql(text, params = []) {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user, password: DB.password, database: DB.name })
  await c.connect()
  try { return (await c.query(text, params)).rows } finally { await c.end() }
}

const fmtSize = (n) => n >= 1024 * 1024 ? (n / 1024 / 1024).toFixed(2) + ' MB'
  : n >= 1024 ? (n / 1024).toFixed(1) + ' KB' : n + ' B'

;(async () => {
  // 1. 桶列表
  const bucketsRes = await signedRequest('GET', '/')
  const buckets = pickAll(bucketsRes.text, 'Name')
  console.log('=== MinIO 桶 ===')
  console.log(`共 ${buckets.length} 个桶：` + buckets.map((b) => `${b} (${pick(bucketsRes.text, 'CreationDate')})`).join(' | '))
  console.log('')

  // 2. 逐桶列对象
  const all = []
  for (const b of buckets) {
    const objs = await listAll(b)
    console.log(`--- 桶 ${b}：${objs.length} 个对象，合计 ${fmtSize(objs.reduce((s, o) => s + o.size, 0))} ---`)
    for (const o of objs) all.push({ bucket: b, ...o })
    if (DUMP) objs.forEach((o) => console.log(`  ${o.lastModified}  ${String(o.size).padStart(8)}  ${o.key}`))
    console.log('')
  }

  // 3. 数据库引用
  const refs = await sql(`
    SELECT f.id AS file_id, f.document_id, f.file_name, f.file_type, f.file_size, f.storage_path, f.parse_status,
           d.title, d.status AS doc_status, d.review_status, c.category_code, d.created_by
    FROM medical_document_file f
    JOIN medical_document d ON d.id = f.document_id
    LEFT JOIN medical_category c ON c.id = d.category_id
    WHERE f.storage_type = 'MINIO'
    ORDER BY f.document_id`)
  const keyOf = (sp) => sp.startsWith(`minio://${MINIO.bucket}/`) ? sp.slice((`minio://${MINIO.bucket}/`).length) : null
  const objKeys = new Set(all.map((o) => `${o.bucket}/${o.key}`))
  const referenced = new Set()
  console.log(`=== 数据库引用（storage_type=MINIO，共 ${refs.length} 条 / ${new Set(refs.map((r) => r.document_id)).size} 篇文档）===`)
  for (const r of refs) {
    const k = keyOf(r.storage_path)
    if (k) referenced.add(`${MINIO.bucket}/${k}`)
    const exists = k && objKeys.has(`${MINIO.bucket}/${k}`)
    console.log(`- [${r.category_code || '-'}] ${r.title} (doc#${r.document_id}, ${r.file_name}, ${fmtSize(r.file_size)}, 解析=${r.parse_status}, 文档=${r.doc_status}) ${exists ? '' : ' <对象缺失!>'}`)
  }
  console.log('')

  // 4. 孤儿对象
  const orphans = all.filter((o) => !referenced.has(`${o.bucket}/${o.key}`))
  console.log(`=== 未被数据库引用的对象：${orphans.length} 个，合计 ${fmtSize(orphans.reduce((s, o) => s + o.size, 0))} ===`)
  for (const o of orphans) {
    console.log(`- ${o.lastModified}  ${fmtSize(o.size).padStart(9)}  ${o.bucket}/${o.key}`)
    if (PREVIEW) {
      const r = await signedRequest('GET', `/${o.bucket}/${o.key}`)
      const text = r.text.replace(/\s+/g, ' ').slice(0, 180)
      console.log(`    预览(${r.status}): ${text}`)
    }
  }
  console.log('')

  // 5. 汇总
  const totalSize = all.reduce((s, o) => s + o.size, 0)
  console.log('=== 汇总 ===')
  console.log(`对象总数        : ${all.length}`)
  console.log(`对象总大小      : ${fmtSize(totalSize)}`)
  console.log(`DB 引用对象     : ${referenced.size}（${refs.length} 条文件记录）`)
  console.log(`未被引用对象    : ${orphans.length}，${fmtSize(orphans.reduce((s, o) => s + o.size, 0))}`)
  const missing = [...referenced].filter((k) => !objKeys.has(k))
  console.log(`DB 引用但对象丢失: ${missing.length}${missing.length ? ' -> ' + missing.join(', ') : ''}`)
})().catch((e) => { console.error('ERROR:', e.message); process.exit(1) })
