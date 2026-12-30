#!/usr/bin/env node
/**
 * 医疗知识切片 → Elasticsearch 导入工具（写入别名 medical_chunk_write，自动带 ingest pipeline）。
 *
 * 用法（在 D:\medical-qa 下执行）：
 *   1) 导入真实知识库（PostgreSQL v_rag_eligible_chunks + 512 维 embedding，幂等覆盖）：
 *        node scripts\es-import.js --from-db
 *   2) 导入 NDJSON 文档（每行一个 JSON 文档，字段见 scripts/es/sample-import.ndjson）：
 *        node scripts\es-import.js --file scripts\es\sample-import.ndjson
 *      缺 embedding 时可加 --embed，由本地 BGE 语义模型（8090）补算 512 维向量：
 *        node scripts\es-import.js --file xxx.ndjson --embed
 *   3) 也兼容直接投喂标准 _bulk NDJSON（首行是 {"index":{...}} 动作行）：
 *        node scripts\es-import.js --file bulk.ndjson
 *
 * 选项：
 *   --es <url>       默认 http://127.0.0.1:9200（或环境变量 ES_URL）
 *   --index <name>   默认 medical_chunk_write（写别名，自动路由到 medical_chunk_v1）
 *   --pipeline <id>  默认 medical_chunk_pipeline
 *   --batch <n>      每批文档数，默认 200
 *   --from-db        从 PostgreSQL 白名单视图导入（需 scripts/node_modules 里的 pg）
 *   --file <path>    NDJSON 文件路径
 *   --embed          为缺少 embedding 的文档调用本地语义模型补算向量
 *
 * 导入完成后索引立即可搜（bulk 带 refresh=wait_for）。
 */
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const ROOT = path.resolve(__dirname, '..');
let CFG = {};
try { CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8')); } catch (_) { /* 允许脱离 deploy.json 运行 */ }

function arg(name, def) {
  const i = process.argv.indexOf(name);
  return i >= 0 && process.argv[i + 1] && !process.argv[i + 1].startsWith('--') ? process.argv[i + 1] : def;
}
const has = (name) => process.argv.includes(name);

const ES = arg('--es', process.env.ES_URL || `http://127.0.0.1:${CFG.ports?.es || 9200}`).replace(/\/+$/, '');
const INDEX = arg('--index', process.env.ES_WRITE_ALIAS || 'medical_chunk_write');
const PIPELINE = arg('--pipeline', process.env.ES_PIPELINE || 'medical_chunk_pipeline');
const BATCH = Math.max(1, Number(arg('--batch', '200')));
const FROM_DB = has('--from-db');
const FILE = arg('--file', '');
const EMBED = has('--embed');

const EMB = CFG.embedding || {};
const EMBED_URL = arg('--embed-url', process.env.EMBEDDING_URL || `http://127.0.0.1:${CFG.ports?.embedding || 8090}/v1/embeddings`).replace(/\/+$/, '');
const EMBED_MODEL = process.env.EMBEDDING_MODEL || EMB.model || 'BAAI/bge-small-zh-v1.5';
const EMBED_TOKEN = process.env.EMBEDDING_API_KEY || EMB.api_key || '';
const EMBED_DIM = Number(process.env.EMBEDDING_DIMENSION || EMB.dimension || 512);

function log(msg) { console.log(`[es-import] ${msg}`); }

async function fetchEmbeddings(texts) {
  const headers = { 'Content-Type': 'application/json' };
  if (EMBED_TOKEN) headers.Authorization = `Bearer ${EMBED_TOKEN}`;
  const res = await fetch(EMBED_URL, {
    method: 'POST',
    headers,
    body: JSON.stringify({ model: EMBED_MODEL, input: texts }),
    signal: AbortSignal.timeout(60000),
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`语义模型调用失败 HTTP ${res.status}: ${text.slice(0, 200)}`);
  const json = JSON.parse(text);
  const data = (json.data || []).sort((a, b) => a.index - b.index);
  if (data.length !== texts.length) throw new Error(`语义模型返回数量不符: 期望 ${texts.length}，实际 ${data.length}`);
  for (const d of data) {
    if (!Array.isArray(d.embedding) || d.embedding.length !== EMBED_DIM) {
      throw new Error(`语义模型返回维度不符: 期望 ${EMBED_DIM}，实际 ${d.embedding?.length}`);
    }
  }
  return data.map((d) => d.embedding);
}

async function loadDocsFromDb() {
  const { Client } = require('pg');
  const db = CFG.database || {};
  const client = new Client({
    host: process.env.DB_HOST || db.host || '127.0.0.1',
    port: Number(process.env.DB_PORT || db.port || 5432),
    user: process.env.DB_USER || db.user || 'medical_qa',
    password: process.env.DB_PASSWORD || db.password || '',
    database: process.env.DB_NAME || db.name || 'medical_qa',
  });
  await client.connect();
  try {
    const sql = `
      SELECT c.chunk_id::text          AS chunk_id,
             c.document_id::text       AS document_id,
             c.chunk_index,
             c.chunk_title,
             c.document_title,
             c.content,
             c.section_path,
             c.source_page,
             c.category_id,
             c.review_status,
             c.status,
             c.token_count,
             c.source,
             c.publisher,
             c.source_url,
             c.version,
             c.content_hash,
             to_char(c.publish_date,   'YYYY-MM-DD') AS publish_date,
             to_char(c.effective_date, 'YYYY-MM-DD') AS effective_date,
             to_char(c.expire_date,    'YYYY-MM-DD') AS expire_date,
             mc.embedding::text        AS embedding_text
      FROM v_rag_eligible_chunks c
      JOIN medical_chunk mc ON mc.id = c.chunk_id
      WHERE mc.embedding IS NOT NULL
      ORDER BY c.document_id, c.chunk_index`;
    const { rows } = await client.query(sql);
    return rows.map((row) => {
      const doc = {};
      for (const [k, v] of Object.entries(row)) {
        if (k === 'embedding_text') continue;
        if (v === null || v === undefined || v === '') continue;
        doc[k] = v;
      }
      doc.embedding = JSON.parse(row.embedding_text);
      return doc;
    });
  } finally {
    await client.end();
  }
}

function loadDocsFromFile(file) {
  const lines = fs.readFileSync(file, 'utf8').split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
  if (!lines.length) throw new Error(`文件为空: ${file}`);
  return lines.map((line, i) => {
    try {
      return JSON.parse(line);
    } catch (e) {
      throw new Error(`第 ${i + 1} 行不是合法 JSON: ${e.message}`);
    }
  });
}

async function postBulk(ndjson, refresh = true) {
  const url = `${ES}/${INDEX}/_bulk?pipeline=${encodeURIComponent(PIPELINE)}${refresh ? '&refresh=wait_for' : ''}`;
  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-ndjson' },
    body: ndjson,
    signal: AbortSignal.timeout(120000),
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch (_) { /* ignore */ }
  if (!res.ok || !json) throw new Error(`Bulk 请求失败 HTTP ${res.status}: ${text.slice(0, 300)}`);
  return json;
}

/** 标准 _bulk 文件：直接投递（自动补 pipeline 与 refresh） */
async function importRawBulk(file) {
  const raw = fs.readFileSync(file, 'utf8');
  const body = raw.endsWith('\n') ? raw : raw + '\n';
  const json = await postBulk(body);
  const items = json.items || [];
  let ok = 0;
  const errors = [];
  for (const it of items) {
    const op = it.index || it.create || it.update || it.delete;
    if (op && op.status >= 200 && op.status < 300) ok++;
    else if (errors.length < 5) errors.push(`${op?._id || '?'}: ${op?.error?.reason || 'unknown'}`);
  }
  log(`raw bulk 模式：成功 ${ok} / 失败 ${items.length - ok}`);
  errors.forEach((e) => log(`  失败样例 -> ${e}`));
  return { ok, failed: items.length - ok };
}

async function importDocs(docs) {
  // 1) 可选：给缺向量的文档补算 embedding
  if (EMBED) {
    const need = docs.filter((d) => !Array.isArray(d.embedding) || d.embedding.length !== EMBED_DIM);
    for (let i = 0; i < need.length; i += 16) {
      const part = need.slice(i, i + 16);
      const vectors = await fetchEmbeddings(part.map((d) => String(d.content || d.chunk_title || '').slice(0, 2000)));
      part.forEach((d, idx) => { d.embedding = vectors[idx]; });
    }
    if (need.length) log(`已为 ${need.length} 条文档补算 ${EMBED_DIM} 维 embedding`);
  }

  let ok = 0;
  const errors = [];
  for (let start = 0; start < docs.length; start += BATCH) {
    const part = docs.slice(start, start + BATCH);
    const lines = [];
    for (const doc of part) {
      const id = doc.chunk_id || doc._id || 'ext-' + crypto.createHash('sha1').update(String(doc.content || JSON.stringify(doc))).digest('hex').slice(0, 24);
      delete doc._id;
      if (!doc.chunk_id) doc.chunk_id = id;
      lines.push(JSON.stringify({ index: { _index: INDEX, _id: String(id) } }));
      lines.push(JSON.stringify(doc));
    }
    const json = await postBulk(lines.join('\n') + '\n', start + BATCH >= docs.length);
    const items = json.items || [];
    for (const it of items) {
      const op = it.index || it.create;
      if (op && op.status >= 200 && op.status < 300) ok++;
      else if (errors.length < 8) errors.push(`${op?._id || '?'}: ${op?.error?.type || 'error'} - ${op?.error?.reason || JSON.stringify(op?.error || {}).slice(0, 160)}`);
    }
  }
  const failed = docs.length - ok;
  log(`文档导入完成：成功 ${ok} / 失败 ${failed}（索引别名 ${INDEX}，pipeline ${PIPELINE}）`);
  errors.forEach((e) => log(`  失败样例 -> ${e}`));
  return { ok, failed };
}

(async () => {
  try {
    if (!FROM_DB && !FILE) {
      console.error('用法: node scripts/es-import.js (--from-db | --file <ndjson>) [--embed] [--index medical_chunk_write]');
      process.exit(2);
    }
    if (FROM_DB) {
      log(`从 PostgreSQL 白名单视图导入（ES=${ES}, 别名=${INDEX}）`);
      const docs = await loadDocsFromDb();
      if (!docs.length) {
        log('没有可导入的切片（v_rag_eligible_chunks 无已向量化的合规切片）');
        process.exit(1);
      }
      log(`读取到 ${docs.length} 条合规切片`);
      const r = await importDocs(docs);
      process.exit(r.failed ? 1 : 0);
    }
    const docs = loadDocsFromFile(FILE);
    // 标准 _bulk NDJSON：首行是动作行
    if (docs.length >= 1 && typeof docs[0] === 'object' && docs[0] !== null) {
      const keys = Object.keys(docs[0]);
      if (keys.length === 1 && ['index', 'create', 'update', 'delete'].includes(keys[0])) {
        log(`检测到标准 _bulk NDJSON（${FILE}），直接投递`);
        const r = await importRawBulk(FILE);
        process.exit(r.failed ? 1 : 0);
      }
    }
    log(`从文件导入 ${docs.length} 条文档（${FILE}）`);
    const r = await importDocs(docs);
    process.exit(r.failed ? 1 : 0);
  } catch (e) {
    console.error(`[es-import] 失败: ${e.message || e}`);
    process.exit(1);
  }
})();
