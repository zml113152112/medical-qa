// 将知识库已有本地文档迁移到 MinIO 并更新 medical_document_file.storage_path
// 幂等可重复执行：已是 minio:// 的记录跳过；上传成功后才更新数据库。
// 仅依赖 Node 标准库 + scripts/node_modules/pg，无需 psql.exe 或 mc.exe。
const fs = require('fs')
const path = require('path')
const crypto = require('crypto')
const { Client } = require('pg')

const ROOT = path.resolve(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'))
const DB = CFG.database
const MINIO = CFG.minio
const PREFIX = 'minio://'

function s3Sign(method, objectPath, payload) {
  const url = new URL(MINIO.endpoint)
  const host = url.host
  const now = new Date()
  const amzdate = now.toISOString().replace(/[-:]/g, '').replace(/\.\d{3}/, '')
  const datestamp = amzdate.slice(0, 8)
  const payloadHash = crypto.createHash('sha256').update(payload).digest('hex')
  const canonicalHeaders = `host:${host}\nx-amz-content-sha256:${payloadHash}\nx-amz-date:${amzdate}\n`
  const signedHeaders = 'host;x-amz-content-sha256;x-amz-date'
  const canonicalRequest = [method, objectPath, '', canonicalHeaders, signedHeaders, payloadHash].join('\n')
  const scope = `${datestamp}/${MINIO.region}/s3/aws4_request`
  const stringToSign = ['AWS4-HMAC-SHA256', amzdate, scope,
    crypto.createHash('sha256').update(canonicalRequest).digest('hex')].join('\n')
  const hmac = (k, m) => crypto.createHmac('sha256', k).update(m).digest()
  let k = hmac('AWS4' + MINIO.secret_key, datestamp)
  k = hmac(k, MINIO.region); k = hmac(k, 's3'); k = hmac(k, 'aws4_request')
  const sig = crypto.createHmac('sha256', k).update(stringToSign).digest('hex')
  return {
    Host: host,
    'x-amz-content-sha256': payloadHash,
    'x-amz-date': amzdate,
    Authorization: `AWS4-HMAC-SHA256 Credential=${MINIO.access_key}/${scope}, SignedHeaders=${signedHeaders}, Signature=${sig}`,
  }
}

async function s3(method, objectPath, payload = Buffer.alloc(0), allowed = [200, 204, 404, 409]) {
  const res = await fetch(MINIO.endpoint + objectPath, {
    method, headers: s3Sign(method, objectPath, payload),
    body: method === 'PUT' && payload.length ? payload : undefined,
  })
  if (!allowed.includes(res.status)) {
    const body = (await res.text()).slice(0, 300)
    throw new Error(`S3 ${method} ${objectPath} -> ${res.status}: ${body}`)
  }
  return res.status
}

async function main() {
  const bucket = MINIO.bucket
  const live = await fetch(MINIO.endpoint + '/minio/health/live')
  if (live.status !== 200) throw new Error('MinIO health check failed: ' + live.status)
  const st = await s3('PUT', '/' + bucket, Buffer.alloc(0), [200, 204, 409])
  console.log(`[minio] bucket=${bucket} ready (PUT status=${st})`)

  const c = new Client({ host: DB.host, port: DB.port, user: DB.user,
                         password: DB.password, database: DB.name })
  await c.connect()
  try {
    const rows = (await c.query('SELECT id, storage_path, file_hash FROM medical_document_file ORDER BY id')).rows
    console.log(`[db] found ${rows.length} file record(s)`)
    let moved = 0, skipped = 0, failed = 0
    for (const row of rows) {
      if (row.storage_path.startsWith(PREFIX)) { skipped++; continue }
      if (!fs.existsSync(row.storage_path)) {
        console.log(`  [WARN] id=${row.id} local file missing: ${row.storage_path}`)
        failed++; continue
      }
      const p = row.storage_path
      const localExt = path.extname(p).replace(/^\./, '').toLowerCase()
      const parentName = path.basename(path.dirname(p))
      const month = /^\d{6}$/.test(parentName) ? parentName : new Date().toISOString().slice(0, 7).replace('-', '')
      const key = `${month}/${row.file_hash}.${localExt}`
      const objPath = '/' + bucket + '/' + key
      const payload = fs.readFileSync(p)
      const head = await s3('HEAD', objPath, Buffer.alloc(0), [200, 404])
      if (head === 404) await s3('PUT', objPath, payload, [200, 204])
      const newPath = PREFIX + bucket + '/' + key
      await c.query("UPDATE medical_document_file SET storage_path=$1, storage_type='MINIO' WHERE id=$2",
                    [newPath, row.id])
      console.log(`  [OK] id=${row.id} -> ${newPath} (${payload.length} bytes)`)
      moved++
    }
    console.log(`[DONE] migrated=${moved}, already_minio=${skipped}, failed=${failed}`)
    if (failed) process.exitCode = 1
  } finally {
    await c.end()
  }
}

main().catch((e) => { console.error('ERROR:', e.message); process.exit(1) })
