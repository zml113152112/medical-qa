const fs = require('fs')
const { Client } = require('pg')
const file = 'D:/git/medical-qa/sql/migration/V3__embedding_semantic_512.sql'
;(async () => {
  const c = new Client({ host: '127.0.0.1', port: 5432, user: 'medical_qa', password: 'CHANGE_ME_DB_PASSWORD', database: 'medical_qa' })
  await c.connect()
  try {
    const before = await c.query("SELECT format_type(atttypid, atttypmod) AS t FROM pg_attribute WHERE attrelid='medical_chunk'::regclass AND attname='embedding'")
    console.log('before:', before.rows[0].t)
    await c.query(fs.readFileSync(file, 'utf8'))
    const after = await c.query("SELECT format_type(atttypid, atttypmod) AS t FROM pg_attribute WHERE attrelid='medical_chunk'::regclass AND attname='embedding'")
    const s = await c.query("SELECT embedding_status, count(*) AS n FROM medical_chunk GROUP BY embedding_status")
    const idx = await c.query("SELECT indexname, indexdef FROM pg_indexes WHERE tablename='medical_chunk' AND indexname='idx_medical_chunk_embedding_hnsw'")
    console.log('after:', after.rows[0].t, 'status:', s.rows, 'hnsw:', idx.rows)
    console.log(after.rows[0].t === 'vector(512)' ? 'V3 OK' : 'V3 FAILED')
  } finally { await c.end() }
})().catch((e) => { console.error('ERROR', e.message); process.exit(1) })
