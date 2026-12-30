const fs = require('fs');
const { Client } = require('pg');

const ROOT = 'D:/git/medical-qa';
const CFG = { host: '127.0.0.1', port: 55432, user: 'medical_qa' };
const out = (...a) => console.log(...a);
let failures = 0;
const check = (name, ok, detail) => {
  out(`${ok ? 'PASS' : 'FAIL'} | ${name}${detail !== undefined ? ' | ' + detail : ''}`);
  if (!ok) failures++;
};

async function main() {
  const admin = new Client({ ...CFG, database: 'postgres' });
  await admin.connect();
  const dbs = await admin.query("SELECT 1 FROM pg_database WHERE datname='medical_qa'");
  if (dbs.rowCount > 0) await admin.query('DROP DATABASE medical_qa WITH (FORCE)');
  await admin.query('CREATE DATABASE medical_qa');
  out('=== STAGE 0: clean database medical_qa created ===');
  await admin.end();

  const c = new Client({ ...CFG, database: 'medical_qa' });
  await c.connect();

  // ---- STAGE 1: phase-1 baseline (init.sql, pgvector extension line skipped: no pgvector DLL on this host) ----
  const initRaw = fs.readFileSync(`${ROOT}/sql/init.sql`, 'utf8');
  const initSql = initRaw.replace(
    'CREATE EXTENSION IF NOT EXISTS vector;',
    '-- [env] pgvector DLL unavailable on this host; V2 does not touch medical_chunk.embedding'
  );
  try {
    await c.query(initSql);
    out('=== STAGE 1: init.sql executed OK ===');
  } catch (e) {
    out('=== STAGE 1 FAILED: ' + e.message + ' ===');
    throw e;
  }
  const baseTables = await c.query(
    "SELECT count(*)::int AS n FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'"
  );
  check('phase-1 baseline tables = 13', baseTables.rows[0].n === 13, baseTables.rows[0].n);

  // ---- STAGE 2: V2 migration, byte-for-byte ----
  const v2 = fs.readFileSync(`${ROOT}/sql/migration/V2__phase2_knowledge_management.sql`, 'utf8');
  try {
    await c.query(v2);
    out('=== STAGE 2: V2 migration executed OK (no errors) ===');
  } catch (e) {
    out('=== STAGE 2 FAILED: ' + e.message + ' ===');
    throw e;
  }

  // ---- STAGE 3: schema verification ----
  const q = async (sql, params) => (await c.query(sql, params)).rows;
  const tables = await q("SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename");
  const names = tables.map(r => r.tablename);
  check('base tables = 16', names.length === 16, names.length);
  for (const t of ['medical_document_file', 'medical_document_parse_task', 'medical_document_review']) {
    check('new table ' + t, names.includes(t));
  }
  const cols = async (t) => (await q(
    "SELECT column_name, data_type FROM information_schema.columns WHERE table_schema='public' AND table_name=$1 ORDER BY ordinal_position", [t]
  ));
  const docCols = await cols('medical_document');
  const chunkCols = await cols('medical_chunk');
  const verCols = await cols('medical_document_version');
  const userCols = await cols('sys_user');
  const tagCols = await cols('medical_tag');
  check('medical_document parse_status added', docCols.some(r => r.column_name === 'parse_status'));
  check('medical_document 17 new cols', docCols.filter(r => /^(parse_status|chunk_count|current_parse_task_id|file_hash|file_type|file_size|review_by|review_time|review_opinion|publish_by|publish_time|offline_by|offline_time|offline_reason|created_by|updated_by|parse_error)$/.test(r.column_name)).length === 17);
  check('medical_chunk 7 new cols (JSONB context_meta)', chunkCols.filter(r => /^(token_count|overlap_token_count|section_path|context_meta|content_hash|embedding_status|indexed_time)$/.test(r.column_name)).length === 7 && chunkCols.find(r => r.column_name === 'context_meta').data_type === 'jsonb');
  check('medical_document_version 4 new cols', verCols.filter(r => /^(file_hash|chunk_count|is_current|update_time)$/.test(r.column_name)).length === 4);
  check('sys_user password_hash + last_login_time', userCols.some(r => r.column_name === 'password_hash') && userCols.some(r => r.column_name === 'last_login_time'));
  check('medical_tag update_time', tagCols.some(r => r.column_name === 'update_time'));

  const viewCols = await cols('v_rag_eligible_chunks');
  check('view columns = 24', viewCols.length === 24, viewCols.length);
  const viewDef = (await q("SELECT pg_get_viewdef('v_rag_eligible_chunks'::regclass, true) AS d"))[0].d;
  out('--- view WHERE clause (from pg_get_viewdef) ---');
  out((viewDef.split('WHERE')[1] || '').split(';')[0].trim());
  check('view keeps review_status=APPROVED filter', /review_status[^=]*=\s*'APPROVED'/.test(viewDef));
  check('view keeps status=PUBLISHED filter', /d\.status[^=]*=\s*'PUBLISHED'/.test(viewDef));
  check('view keeps expire_date filter', /d\.expire_date\s*>=\s*CURRENT_DATE/.test(viewDef));

  const idx = await q("SELECT indexname FROM pg_indexes WHERE schemaname='public'");
  check('uq_doc_version_current partial unique index', idx.some(r => r.indexname === 'uq_doc_version_current'));
  check('idx_medical_chunk_context_meta GIN index', idx.some(r => r.indexname === 'idx_medical_chunk_context_meta'));
  const trg = await q("SELECT tgname FROM pg_trigger WHERE NOT tgisinternal");
  check('7 update_time triggers', trg.length === 7, trg.length);
  const cons = await q("SELECT conname FROM pg_constraint WHERE connamespace='public'::regnamespace AND contype='c'");
  check('new CHECK constraints present', cons.some(r => r.conname === 'ck_medical_document_parse_status') && cons.some(r => r.conname === 'ck_medical_chunk_embedding_status'));
  const fn = await q("SELECT proname FROM pg_proc WHERE proname='fn_set_update_time'");
  check('trigger function fn_set_update_time exists', fn.length === 1);

  // ---- STAGE 4: data-level verification (state flow, constraints, cascade, view) ----
  out('=== STAGE 4: data-level verification ===');
  await c.query(`INSERT INTO medical_document (id,title,category_id,version,review_status,status,parse_status,chunk_count,created_by)
    VALUES (9001,'高血压科普',101,'v1.0','PENDING','DRAFT','PENDING',0,'admin')`);
  await c.query(`INSERT INTO medical_document_file (id,document_id,version_no,file_name,file_type,file_size,file_hash,storage_path)
    VALUES (9101,9001,'v1.0','guide.pdf','PDF',1024,'abc123','./data/guide.pdf')`);
  await c.query(`INSERT INTO medical_document_parse_task (id,document_id,file_id,status,stage,progress)
    VALUES (9201,9001,9101,'PARSED','DONE',100)`);
  await c.query(`INSERT INTO medical_document_version (id,document_id,version_no,title,is_current)
    VALUES (9301,9001,'v1.0','高血压科普',true)`);
  await c.query(`INSERT INTO medical_chunk (id,document_id,chunk_index,title,content,token_count,overlap_token_count,
      section_path,context_meta,content_hash,source_page,status)
    VALUES (9401,9001,0,'临床表现','血压测量与生活方式科普',620,100,'第 2 章 / 2.1 临床表现',
      '{"scope":"成人原发性高血压科普","evidenceLevel":"指南共识"}'::jsonb,'hash001','P12','ENABLED')`);
  await c.query(`INSERT INTO medical_document_review (id,document_id,version_no,action,result,reviewer,opinion)
    VALUES (9501,9001,'v1.0','APPROVE','APPROVED','reviewer01','符合科普要求')`);

  const before = await q('SELECT count(*)::int AS n FROM v_rag_eligible_chunks');
  check('white-list view empty before publish', before[0].n === 0, before[0].n);

  await c.query(`UPDATE medical_document SET review_status='APPROVED', status='PUBLISHED', parse_status='PARSED', chunk_count=1 WHERE id=9001`);
  const after = await q('SELECT * FROM v_rag_eligible_chunks');
  check('view returns 1 chunk after publish', after.length === 1, after.length);
  if (after.length === 1) {
    check('view appended columns populated', after[0].section_path === '第 2 章 / 2.1 临床表现' && after[0].token_count === 620 && after[0].embedding_status === 'NOT_INDEXED' && after[0].context_meta && after[0].context_meta.evidenceLevel === '指南共识');
  }
  const upd = await q('SELECT update_time, create_time FROM medical_document WHERE id=9001');
  check('update_time trigger fired', new Date(upd[0].update_time) >= new Date(upd[0].create_time));

  let blocked = false;
  try { await c.query("UPDATE medical_document SET parse_status='BAD' WHERE id=9001"); } catch (e) { blocked = /ck_medical_document_parse_status/.test(e.message); }
  check('CHECK constraint rejects invalid parse_status', blocked);
  let blocked2 = false;
  try { await c.query("UPDATE medical_chunk SET token_count=99999 WHERE id=9401"); } catch (e) { blocked2 = /ck_medical_chunk_token_count/.test(e.message); }
  check('CHECK constraint rejects invalid token_count', blocked2);
  let blocked3 = false;
  try { await c.query(`INSERT INTO medical_document_version (id,document_id,version_no,title,is_current) VALUES (9302,9001,'v1.1','x',true)`); } catch (e) { blocked3 = /uq_doc_version_current/.test(e.message); }
  check('partial unique index rejects 2nd current version', blocked3);

  const exp = await q(`SELECT count(*)::int AS n FROM v_rag_eligible_chunks WHERE document_id=9001`);
  await c.query(`UPDATE medical_document SET expire_date='2020-01-01' WHERE id=9001`);
  const exp2 = await q(`SELECT count(*)::int AS n FROM v_rag_eligible_chunks WHERE document_id=9001`);
  check('expired knowledge excluded from view', exp[0].n === 1 && exp2[0].n === 0);

  await c.query('DELETE FROM medical_document WHERE id=9001');
  const left = await q(`SELECT
    (SELECT count(*) FROM medical_document_file WHERE document_id=9001) AS f,
    (SELECT count(*) FROM medical_document_parse_task WHERE document_id=9001) AS t,
    (SELECT count(*) FROM medical_document_version WHERE document_id=9001) AS v,
    (SELECT count(*) FROM medical_chunk WHERE document_id=9001) AS ch,
    (SELECT count(*) FROM medical_document_review WHERE document_id=9001) AS r`);
  check('cascade delete cleans children (incl. vector rows)', Object.values(left[0]).every(v => Number(v) === 0), JSON.stringify(left[0]));

  // ---- STAGE 5: idempotency ----
  out('=== STAGE 5: re-run V2 to verify idempotency ===');
  try {
    await c.query(v2);
    check('V2 second run OK', true);
  } catch (e) {
    check('V2 second run OK', false, e.message);
  }
  const t2 = await q("SELECT count(*)::int AS n FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'");
  const vc2 = await cols('v_rag_eligible_chunks');
  check('still 16 tables / 24 view cols', t2[0].n === 16 && vc2.length === 24, `${t2[0].n} tables, ${vc2.length} cols`);

  await c.end();
  out(`\n=== RESULT: ${failures === 0 ? 'ALL PASS' : failures + ' FAILED'} ===`);
  process.exit(failures === 0 ? 0 : 1);
}
main().catch(e => { console.error('FATAL:', e.message); process.exit(2); });
