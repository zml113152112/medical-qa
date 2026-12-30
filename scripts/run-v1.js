const fs = require('fs');
const { Client } = require('pg');
const ROOT = 'D:/git/medical-qa';
const out = (...a) => console.log(...a);
let failures = 0;
const check = (name, ok, detail) => {
  out(`${ok ? 'PASS' : 'FAIL'} | ${name}${detail !== undefined ? ' | ' + detail : ''}`);
  if (!ok) failures++;
};

async function main() {
  const c = new Client({ host: '127.0.0.1', port: 55432, user: 'medical_qa', database: 'medical_qa' });
  await c.connect();
  const q = async (sql, params) => (await c.query(sql, params)).rows;

  // ---- STAGE 1: load extension ----
  try {
    await c.query('CREATE EXTENSION IF NOT EXISTS vector');
    out('=== STAGE 1: CREATE EXTENSION vector OK ===');
  } catch (e) {
    out('=== STAGE 1 FAILED: ' + e.message + ' ===');
    throw e;
  }
  const ext = await q("SELECT extname, extversion FROM pg_extension WHERE extname='vector'");
  check('pgvector extension installed', ext.length === 1, ext.length ? ext[0].extversion : 'missing');
  const vt = await q("SELECT '[1,2,3]'::vector AS v");
  check('vector data type usable', String(vt[0].v) === '[1,2,3]', String(vt[0].v));

  // ---- STAGE 2: V1 script, byte-for-byte ----
  const v1 = fs.readFileSync(`${ROOT}/sql/migration/V1__pgvector_embedding.sql`, 'utf8');
  try {
    await c.query(v1);
    out('=== STAGE 2: V1__pgvector_embedding.sql executed OK (no errors) ===');
  } catch (e) {
    out('=== STAGE 2 FAILED: ' + e.message + ' ===');
    throw e;
  }

  // ---- STAGE 3: schema verification ----
  const typ = await q(`SELECT format_type(a.atttypid, a.atttypmod) AS t
    FROM pg_attribute a WHERE a.attrelid='medical_chunk'::regclass AND a.attname='embedding'`);
  check('embedding column = vector(1536)', typ[0].t === 'vector(1536)', typ[0].t);
  const idx = await q("SELECT indexname, indexdef FROM pg_indexes WHERE tablename='medical_chunk' AND indexname='idx_medical_chunk_embedding_hnsw'");
  check('HNSW index created', idx.length === 1, idx.length ? idx[0].indexdef : 'missing');
  const am = await q(`SELECT am.amname FROM pg_class cl JOIN pg_am am ON am.oid=cl.relam WHERE cl.relname='idx_medical_chunk_embedding_hnsw'`);
  check('index access method = hnsw', am.length === 1 && am[0].amname === 'hnsw', am.length ? am[0].amname : 'missing');
  const opc = await q(`SELECT op.opcname FROM pg_opclass op JOIN pg_am am ON am.oid=op.opcmethod WHERE op.opcname='vector_cosine_ops'`);
  check('vector_cosine_ops opclass available', opc.length >= 1);
  const tables = await q("SELECT count(*)::int AS n FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'");
  check('still 16 base tables after V1', tables[0].n === 16, tables[0].n);
  const vcols = await q("SELECT count(*)::int AS n FROM information_schema.columns WHERE table_schema='public' AND table_name='v_rag_eligible_chunks'");
  check('V2 view still 24 cols', vcols[0].n === 24, vcols[0].n);
  const viewOk = await q('SELECT count(*)::int AS n FROM v_rag_eligible_chunks');
  check('V2 white-list view still queryable', viewOk.length === 1, `${viewOk[0].n} rows`);

  // ---- STAGE 4: real vector data + cosine search + cascade on vector rows ----
  out('=== STAGE 4: vector data-level verification ===');
  const vec = '[' + Array.from({ length: 1536 }, (_, i) => (i === 0 ? '1' : (i === 1 ? '0.5' : '0'))).join(',') + ']';
  await c.query(`INSERT INTO medical_document (id,title,category_id,version,review_status,status,parse_status,chunk_count,created_by)
    VALUES (9001,'高血压科普',101,'v1.0','APPROVED','PUBLISHED','PARSED',1,'admin')`);
  await c.query(`INSERT INTO medical_chunk (id,document_id,chunk_index,title,content,token_count,overlap_token_count,
      section_path,context_meta,content_hash,source_page,status,embedding,embedding_status)
    VALUES (9401,9001,0,'临床表现','血压测量与生活方式科普',620,100,'第 2 章 / 2.1 临床表现',
      '{"scope":"成人原发性高血压科普","evidenceLevel":"指南共识"}'::jsonb,'hash001','P12','ENABLED',$1::vector,'INDEXED')`, [vec]);
  const stored = await q('SELECT vector_dims(embedding) AS d, embedding_status FROM medical_chunk WHERE id=9401');
  check('1536-dim vector stored', stored[0].d === 1536 && stored[0].embedding_status === 'INDEXED', JSON.stringify(stored[0]));
  const sim = await q(`SELECT 1 - (embedding <=> $1::vector) AS cosine_similarity FROM medical_chunk WHERE embedding IS NOT NULL`, [vec]);
  check('cosine distance operator works with HNSW opclass', sim.length === 1 && Math.abs(sim[0].cosine_similarity - 1) < 1e-6, sim.length ? sim[0].cosine_similarity : 'no rows');
  const eligible = await q('SELECT chunk_id, document_title, section_path, embedding_status FROM v_rag_eligible_chunks');
  check('published vector chunk visible in white-list view', eligible.length === 1 && eligible[0].section_path === '第 2 章 / 2.1 临床表现', JSON.stringify(eligible[0] || {}));

  await c.query('DELETE FROM medical_document WHERE id=9001');
  const afterDel = await q('SELECT count(*)::int AS n FROM medical_chunk WHERE id=9401');
  const idxSize = await q("SELECT pg_relation_size('idx_medical_chunk_embedding_hnsw') AS s");
  check('cascade delete removes vector row (5.4 req.6)', afterDel[0].n === 0, `rows=${afterDel[0].n}, hnsw_size=${idxSize[0].s}`);

  // ---- STAGE 5: V2 idempotency AFTER V1 ----
  const v2 = fs.readFileSync(`${ROOT}/sql/migration/V2__phase2_knowledge_management.sql`, 'utf8');
  try { await c.query(v2); check('V2 re-run OK after V1 (compatible)', true); }
  catch (e) { check('V2 re-run OK after V1 (compatible)', false, e.message); }
  const embType2 = await q(`SELECT format_type(a.atttypid, a.atttypmod) AS t FROM pg_attribute a WHERE a.attrelid='medical_chunk'::regclass AND a.attname='embedding'`);
  check('V2 did not revert embedding to TEXT', embType2[0].t === 'vector(1536)', embType2[0].t);

  // ---- STAGE 6: V1 re-run behavior (one-shot script caveat) ----
  out('=== STAGE 6: V1 re-run behavior ===');
  await c.query('DELETE FROM medical_document WHERE id=9002');
  await c.query(`INSERT INTO medical_document (id,title,category_id,version,review_status,status,parse_status,chunk_count)
    VALUES (9002,'v1 rerun test',101,'v1.0','APPROVED','PUBLISHED','PARSED',1)`);
  await c.query(`INSERT INTO medical_chunk (id,document_id,chunk_index,content,embedding) VALUES (9402,9002,0,'x',$1::vector)`, [vec]);
  await c.query(v1);
  const cleared = await q('SELECT embedding FROM medical_chunk WHERE id=9402');
  check('V1 second run executes OK (idempotent DDL)', true);
  out(`NOTE | V1 re-run sets existing embedding to NULL (USING NULL::vector(1536)): ${cleared[0].embedding === null ? 'CONFIRMED' : 'NOT CLEARED'} — one-shot script, run only once`);
  await c.query('DELETE FROM medical_document WHERE id=9002');

  await c.end();
  out(`\n=== RESULT: ${failures === 0 ? 'ALL PASS' : failures + ' FAILED'} ===`);
  process.exit(failures === 0 ? 0 : 1);
}
main().catch(e => { console.error('FATAL:', e.message); process.exit(2); });
