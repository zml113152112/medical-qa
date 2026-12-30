/**
 * 双路召回（BM25 词法 + kNN 向量 → PG 白名单 → 加权融合）召回率评测。
 *
 * 用法：
 *   node scripts/eval-dual-recall.js              # 单条切片：两路明细 + 真实融合排名
 *   node scripts/eval-dual-recall.js --all        # 追加全量 227 条切片 leave-one-out 汇总
 *
 * 结果落盘（每次运行自动保存，也可用 EVAL_OUT_DIR 改目录）：
 *   reports/dual-recall-<时间戳>.txt / dual-recall-latest.txt    完整输出文本
 *   reports/dual-recall-<时间戳>.json / dual-recall-latest.json  --all 时逐切片排名明细
 *
 * 说明：
 *   - 词法/向量两路单独查询直连 ES，查询体与 EsQueryBuilder 保持一致，合规过滤与 v_rag_eligible_chunks 对齐；
 *   - 融合结果走真实后端 `GET /api/v1/knowledge/rag/search?topK=20`（EsHybridSearchService）；
 *   - 「召回」判定 = 目标切片 chunk_id 出现在返回列表前 K 名。
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const CFG = require('../config/deploy.json');

const GW = CFG.ports.gateway;
const ES = 'http://127.0.0.1:9200';
const EMB_URL = 'http://127.0.0.1:8090/v1/embeddings';
const EMB_KEY = process.env.EMBEDDING_API_KEY || CFG.embedding?.api_key || '';
if (!EMB_KEY) {
  console.error('缺少 EMBEDDING_API_KEY（环境变量或 config/deploy.json embedding.api_key），无法调用向量服务');
  process.exit(1);
}
const EMB_MODEL = process.env.EMBEDDING_MODEL || 'BAAI/bge-small-zh-v1.5';
const READ = 'medical_chunk_read';
const TOPK = 20;
const TARGET_ID = '2136173376526299138';
const OUT_DIR = process.env.EVAL_OUT_DIR || path.join(__dirname, '..', 'reports');

function es(method, path, body) {
  return new Promise((resolve, reject) => {
    const data = body == null ? '' : JSON.stringify(body);
    const u = new URL(ES + path);
    const r = http.request({
      host: u.hostname, port: u.port, path: u.pathname + u.search, method,
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data) },
    }, (x) => {
      let d = '';
      x.on('data', (c) => (d += c));
      x.on('end', () => { try { resolve(JSON.parse(d)); } catch (e) { reject(new Error('ES bad json: ' + d.slice(0, 200))); } });
    });
    r.on('error', reject);
    if (data) r.write(data);
    r.end();
  });
}

function gw(method, path, body, token) {
  return new Promise((resolve, reject) => {
    const data = body == null ? '' : JSON.stringify(body);
    const r = http.request({
      host: '127.0.0.1', port: GW, path: '/api/v1' + path, method,
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data), ...(token ? { Authorization: 'Bearer ' + token } : {}) },
    }, (x) => {
      let d = '';
      x.on('data', (c) => (d += c));
      x.on('end', () => { try { resolve(JSON.parse(d)); } catch (e) { reject(new Error('GW bad json: ' + d.slice(0, 200))); } });
    });
    r.on('error', reject);
    if (data) r.write(data);
    r.end();
  });
}

function embed(text) {
  return new Promise((resolve, reject) => {
    const data = JSON.stringify({ model: EMB_MODEL, input: text });
    const u = new URL(EMB_URL);
    const r = http.request({
      host: u.hostname, port: u.port, path: u.pathname, method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data), Authorization: 'Bearer ' + EMB_KEY },
    }, (x) => {
      let d = '';
      x.on('data', (c) => (d += c));
      x.on('end', () => { try { resolve(JSON.parse(d).data[0].embedding); } catch (e) { reject(new Error('embed bad: ' + d.slice(0, 200))); } });
    });
    r.on('error', reject);
    r.write(data);
    r.end();
  });
}

function eligibleFilter() {
  const missing = (field) => ({ bool: { must_not: [{ exists: { field } }] } });
  return [
    { term: { review_status: 'APPROVED' } },
    { term: { status: 'PUBLISHED' } },
    { bool: { should: [{ range: { effective_date: { lte: 'now/d' } } }, missing('effective_date')], minimum_should_match: 1 } },
    { bool: { should: [{ range: { expire_date: { gte: 'now/d' } } }, missing('expire_date')], minimum_should_match: 1 } },
  ];
}

async function lexical(question, size) {
  const body = {
    size, track_total_hits: false,
    _source: ['chunk_id', 'document_title', 'chunk_title'],
    query: {
      bool: {
        must: [{ multi_match: { query: question, fields: ['chunk_title^3', 'document_title^2', 'section_path^2', 'content^1'], type: 'best_fields', tie_breaker: 0.3 } }],
        filter: eligibleFilter(),
      },
    },
  };
  const j = await es('POST', `/${READ}/_search`, body);
  return (j.hits?.hits || []).map((h) => ({ chunkId: String(h._source.chunk_id), doc: h._source.document_title, title: h._source.chunk_title, raw: h._score }));
}

async function knn(vector, k, numCandidates) {
  const body = {
    size: k, track_total_hits: false,
    _source: ['chunk_id', 'document_title', 'chunk_title'],
    knn: { field: 'embedding', query_vector: vector, k, num_candidates: Math.max(k, numCandidates), filter: { bool: { must: eligibleFilter() } } },
  };
  const j = await es('POST', `/${READ}/_search`, body);
  return (j.hits?.hits || []).map((h) => ({ chunkId: String(h._source.chunk_id), doc: h._source.document_title, title: h._source.chunk_title, raw: h._score }));
}

function rankOf(list, id) {
  const i = list.findIndex((x) => String(x.chunkId) === String(id));
  return i < 0 ? 0 : i + 1;
}

function brief(list, n) {
  return list.slice(0, n).map((x, i) => `${i + 1}.${x.title} (${x.raw.toFixed(3)})`).join(' | ');
}

async function single(token) {
  const doc = (await es('GET', `/${READ}/_doc/${TARGET_ID}`))._source;
  console.log('================ 单条切片：双路召回明细 ================');
  console.log(`目标切片: ${TARGET_ID} | ${doc.document_title} / ${doc.chunk_title} (chunk_index=${doc.chunk_index}, page=${doc.source_page})`);
  console.log(`正文(${doc.content.length}字): ${doc.content.replace(/\s+/g, ' ').slice(0, 110)}...`);
  console.log(`ES embedding: ${(doc.embedding || []).length} 维\n`);

  const body = doc.content.split('\n').filter((l) => !l.startsWith('【说明】')).join('\n').trim();
  const cases = [
    { name: '切片正文全文（自查询上限校验）', q: body },
    { name: '切片小标题（短查询）', q: doc.chunk_title },
    { name: '自然提问（人工问题）', q: '痛风患者血尿酸要控制在多少？' },
  ];

  for (const c of cases) {
    const lex = await lexical(c.q, TOPK);
    const vec = await knn(await embed(c.q), TOPK, 100);
    const fused = await gw('GET', `/knowledge/rag/search?question=${encodeURIComponent(c.q)}&topK=${TOPK}`, null, token);
    const items = fused.data || [];
    const lr = rankOf(lex, TARGET_ID);
    const vr = rankOf(vec, TARGET_ID);
    const fr = rankOf(items.map((x) => ({ chunkId: x.chunkId })), TARGET_ID);
    const hit = fr > 0 ? items[fr - 1] : null;
    console.log(`---- 查询：${c.name} ----`);
    console.log(`  查询文本: ${c.q.replace(/\s+/g, ' ').slice(0, 80)}${c.q.length > 80 ? '...' : ''}`);
    console.log(`  [词法 BM25] TOP3: ${brief(lex, 3) || '(无命中)'}  → 目标切片排名=${lr || '>20(未进候选)'}`);
    console.log(`  [向量 kNN ] TOP3: ${brief(vec, 3) || '(无命中)'}  → 目标切片排名=${vr || '>20(未进候选)'}`);
    console.log(`  [融合结果 ] 返回${items.length}条 → 目标切片排名=${fr || '>20(未召回)'}`
      + (hit ? ` | lex=${hit.lexicalScore} vec=${hit.vectorScore} score=${hit.score} retriever=${hit.retriever}` : ''));
    console.log(`  融合 TOP5: ${items.slice(0, 5).map((x, i) => `${i + 1}.${x.chunkTitle}(${x.score})`).join(' | ')}\n`);
  }
}

async function fetchChunks() {
  const j = await es('POST', `/${READ}/_search`, {
    size: 500, track_total_hits: false,
    _source: ['chunk_id', 'chunk_title', 'document_title', 'content'],
    query: { match_all: {} },
  });
  return (j.hits?.hits || []).map((h) => h._source);
}

async function pool(items, limit, fn) {
  const out = new Array(items.length);
  let next = 0;
  async function worker() {
    while (true) {
      const i = next++;
      if (i >= items.length) return;
      out[i] = await fn(items[i], i);
    }
  }
  await Promise.all(Array.from({ length: limit }, worker));
  return out;
}

async function evaluate(token, chunks, name, queryFn) {
  const rec = { n: chunks.length, hits: [0, 0, 0, 0, 0], mrr: 0, both: 0, onlyLex: 0, onlyVec: 0, none: 0, miss: 0, ranks: [] };
  const ks = [1, 3, 5, 10, 20];
  await pool(chunks, 3, async (c) => {
    const q = queryFn(c);
    const r = await gw('GET', `/knowledge/rag/search?question=${encodeURIComponent(q)}&topK=${TOPK}`, null, token);
    const items = r.data || [];
    const rank = rankOf(items, c.chunk_id);
    rec.ranks.push(rank);
    if (!rank) { rec.miss++; return; }
    ks.forEach((k, i) => { if (rank <= k) rec.hits[i]++; });
    rec.mrr += 1 / rank;
    const it = items[rank - 1];
    const hasLex = it.lexicalScore > 0;
    const hasVec = it.vectorScore > 0;
    if (hasLex && hasVec) rec.both++;
    else if (hasLex) rec.onlyLex++;
    else if (hasVec) rec.onlyVec++;
    else rec.none++;
  });
  const pct = (x) => ((100 * x) / rec.n).toFixed(1) + '%';
  console.log(`\n---- 查询模式：${name}（n=${rec.n}）----`);
  console.log(`  Recall@1=${pct(rec.hits[0])} (@3=${pct(rec.hits[1])} @5=${pct(rec.hits[2])} @10=${pct(rec.hits[3])} @20=${pct(rec.hits[4])})  MRR=${(rec.mrr / rec.n).toFixed(4)}  未进Top20=${rec.miss}`);
  console.log(`  命中条目贡献：双路均有分=${rec.both} 仅词法=${rec.onlyLex} 仅向量=${rec.onlyVec} 两路分均0(仅靠阈值?)=${rec.none}`);
  return rec;
}

async function main() {
  const A = CFG.admin || {};
  fs.mkdirSync(OUT_DIR, { recursive: true });
  const now = new Date();
  const pad = (n) => String(n).padStart(2, '0');
  const stamp = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`;
  const lines = [];
  const origLog = console.log;
  console.log = (...a) => { const s = a.join(' '); lines.push(s); origLog(s); };
  const report = {
    evaluatedAt: now.toISOString(), es: ES, indexReadAlias: READ, topK: TOPK,
    fusion: { lexicalWeight: 0.45, vectorWeight: 0.55, minScore: 0.12 }, modes: [],
  };
  try {
    console.log(`[评测时间] ${now.toLocaleString('zh-CN')}  ES=${ES}  读别名=${READ}  topK=${TOPK}`);
    const loginRes = await gw('POST', '/auth/login', { username: A.username, password: A.password }, null);
    const token = loginRes?.data?.token;
    if (!token) throw new Error('登录失败: ' + JSON.stringify(loginRes).slice(0, 200));
    await single(token);

    if (!process.argv.includes('--all')) return;
    const chunks = await fetchChunks();
    console.log('================ 全量 leave-one-out 召回率 ================');
    console.log(`切片总数=${chunks.length}，topK=${TOPK}，融合权重 lex=0.45 vec=0.55 minScore=0.12，并发=3`);
    console.log('注：后端调试接口为 GET（网关 HTTP 请求行上限 4096 字节），正文查询截取前 300 字（中文 URL 编码约 2700 字节）\n');
    const cleanBody = (c) => c.content.split('\n').filter((l) => !l.startsWith('【说明】')).join('\n').trim().slice(0, 300);
    const modes = [
      ['content', '正文全文（query=切片正文，自查询上限校验）', cleanBody],
      ['chunk_title', '切片小标题（query=chunk_title，短查询）', (c) => c.chunk_title],
      ['doc_title+chunk_title', '文档标题+小标题（query=document_title + chunk_title）', (c) => `${c.document_title} ${c.chunk_title}`],
    ];
    for (const [key, label, fn] of modes) {
      const rec = await evaluate(token, chunks, label, fn);
      report.modes.push({
        key, label, n: rec.n, topK: TOPK,
        recall: { at1: rec.hits[0] / rec.n, at3: rec.hits[1] / rec.n, at5: rec.hits[2] / rec.n, at10: rec.hits[3] / rec.n, at20: rec.hits[4] / rec.n },
        mrr: rec.mrr / rec.n, missTop20: rec.miss,
        contribution: { both: rec.both, lexicalOnly: rec.onlyLex, vectorOnly: rec.onlyVec, neither: rec.none },
        items: chunks.map((c, i) => ({ chunkId: String(c.chunk_id), documentTitle: c.document_title, chunkTitle: c.chunk_title, rank: rec.ranks[i] })),
      });
    }
  } finally {
    console.log = origLog;
    const txt = path.join(OUT_DIR, `dual-recall-${stamp}.txt`);
    const latestTxt = path.join(OUT_DIR, 'dual-recall-latest.txt');
    fs.writeFileSync(txt, lines.join('\n') + '\n', 'utf8');
    fs.copyFileSync(txt, latestTxt);
    origLog(`\n[已保存] ${txt}`);
    origLog(`[最近一次] ${latestTxt}`);
    if (report.modes.length) {
      const json = path.join(OUT_DIR, `dual-recall-${stamp}.json`);
      const latestJson = path.join(OUT_DIR, 'dual-recall-latest.json');
      fs.writeFileSync(json, JSON.stringify(report, null, 2), 'utf8');
      fs.copyFileSync(json, latestJson);
      origLog(`[数据JSON] ${json}`);
      origLog(`[最近一次JSON] ${latestJson}`);
    }
  }
}

main().catch((e) => { console.error('FAIL:', e.message); process.exit(1); });
