/**
 * 批量发布「已审核通过但未发布」的文档：
 *   medical_document: review_status='APPROVED' 且 status IN ('DRAFT','OFFLINE') 且 parse_status='PARSED' 且 chunk_count>0
 * 以 ADMIN 账号经网关逐篇调用 POST /api/v1/knowledge/document/{id}/publish（触发审计与 ChunkIndexEvent.refresh 回写 ES）。
 *
 * 用法：
 *   node scripts/publish-approved.js [--apply] [--ids id1,id2] [--limit N]
 *   默认 dry-run；--apply 才发布。发布后调用 ES compensate 并校验 PG 白名单切片数 = ES _count，不一致则 exit 1。
 *   报告写到 D:/medical-qa/reports/publish-approved-<ts>.json
 */
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { Client } = require('./node_modules/pg');
const CFG = require('../config/deploy.json');

const ROOT = 'D:/medical-qa';
const GW = CFG.ports.gateway;
const A = CFG.admin || {};
const DB = CFG.database;
const args = process.argv.slice(2);
const has = (k) => args.includes(k);
const val = (k, d) => { const i = args.indexOf(k); return i >= 0 && args[i + 1] ? args[i + 1] : d; };
const APPLY = has('--apply');
const LIMIT = parseInt(val('--limit', '0'), 10) || 0;
const IDS = val('--ids', null) ? val('--ids', null).split(',').map(s => s.trim()).filter(Boolean) : null;
const OUT_DIR = val('--out', path.join(ROOT, 'reports'));

function gw(method, p, body, token) {
  return new Promise((resolve, reject) => {
    const data = body == null ? '' : JSON.stringify(body);
    const r = http.request({
      host: '127.0.0.1', port: GW, path: '/api/v1' + p, method,
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data), ...(token ? { Authorization: 'Bearer ' + token } : {}) },
    }, x => { let d = ''; x.on('data', c => d += c); x.on('end', () => { try { resolve(JSON.parse(d)); } catch (e) { reject(new Error('bad json: ' + d.slice(0, 200))); } }); });
    r.on('error', reject); if (data) r.write(data); r.end();
  });
}
function esCount() {
  return new Promise((resolve, reject) => {
    const es = CFG.elasticsearch || {};
    const req = http.request({ host: es.host || '127.0.0.1', port: es.port || 9200, path: '/medical_chunk_read/_count', method: 'GET', auth: es.user ? `${es.user}:${es.password}` : undefined }, res => {
      let b = ''; res.on('data', d => b += d); res.on('end', () => { try { resolve(JSON.parse(b).count); } catch (e) { reject(new Error('bad es json: ' + b.slice(0, 120))); } });
    });
    req.on('error', reject); req.end();
  });
}
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function main() {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user, password: DB.password, database: DB.name });
  await c.connect();
  const params = [];
  let where = "review_status='APPROVED' AND status IN ('DRAFT','OFFLINE') AND parse_status='PARSED' AND chunk_count>0";
  if (IDS) { params.push(IDS); where += ` AND id = ANY($${params.length}::bigint[])`; }
  const rows = (await c.query(`SELECT id, title, status, review_status, chunk_count FROM medical_document WHERE ${where} ORDER BY id`, params)).rows;
  const cands = LIMIT > 0 ? rows.slice(0, LIMIT) : rows;
  console.log(`待发布候选（APPROVED + DRAFT/OFFLINE + PARSED）: ${rows.length} 篇${LIMIT ? '，本次处理前 ' + cands.length + ' 篇' : ''}`);
  if (cands.length) console.log('样例: ' + cands.slice(0, 5).map(r => `${r.id} ${r.title} [${r.status}]`).join(' | '));

  if (!APPLY) {
    console.log('\n[dry-run] 未发布。确认后加 --apply。');
    await c.end();
    return;
  }
  if (!cands.length) { console.log('没有可发布的文档。'); await c.end(); return; }

  const login = await gw('POST', '/auth/login', { username: A.username, password: A.password });
  const token = login && login.data && login.data.token;
  if (!token) { await c.end(); throw new Error('管理员登录失败: ' + JSON.stringify(login).slice(0, 200)); }

  const t0 = Date.now();
  const results = [];
  let ok = 0, fail = 0;
  for (const doc of cands) {
    const id = String(doc.id);
    try {
      const r = await gw('POST', `/knowledge/document/${id}/publish`, {}, token);
      if (r && r.code === 200) { ok++; results.push({ id, title: doc.title, ok: true, result: r.data && { status: r.data.status, publishTime: r.data.publishTime, eligibleChunkCount: r.data.eligibleChunkCount } }); }
      else { fail++; results.push({ id, title: doc.title, ok: false, error: JSON.stringify(r).slice(0, 180) }); }
    } catch (e) { fail++; results.push({ id, title: doc.title, ok: false, error: e.message }); }
    await sleep(10);
  }
  console.log(`发布完成：成功 ${ok} | 失败 ${fail} | 用时 ${Date.now() - t0}ms`);
  if (fail) console.log('失败样例: ' + results.filter(r => !r.ok).slice(0, 5).map(r => `${r.id} ${r.error}`).join(' | '));

  // 触发 ES 补偿（publish 的刷新事件为异步，补偿保证立即可见）
  let compensate = null;
  try { compensate = await gw('POST', '/knowledge/rag/es/compensate', {}, token); } catch (e) { compensate = { error: e.message }; }
  await sleep(1200);

  const pgEligible = (await c.query('SELECT count(*)::int n FROM v_rag_eligible_chunks')).rows[0].n;
  let esN = null; try { esN = await esCount(); } catch (e) { esN = 'ERR ' + e.message; }
  const dist = (await c.query('SELECT status, review_status, count(*)::int n FROM medical_document GROUP BY 1,2 ORDER BY 3 DESC')).rows;
  console.log(`校验：PG 白名单切片 ${pgEligible} | ES 计数 ${esN} | 状态分布 ${JSON.stringify(dist)}`);

  const ts = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  fs.mkdirSync(OUT_DIR, { recursive: true });
  const reportPath = path.join(OUT_DIR, `publish-approved-${ts}.json`);
  fs.writeFileSync(reportPath, JSON.stringify({
    at: new Date().toISOString(), apply: true, total: cands.length, ok, failed: fail,
    pgEligible, esCount: esN, consistent: pgEligible === esN, compensate: compensate && compensate.data ? compensate.data : compensate,
    documentStates: dist, results,
  }, null, 2));
  console.log('报告: ' + reportPath);
  await c.end();
  process.exit(fail || pgEligible !== esN ? 1 : 0);
}
main().catch(e => { console.error('FAIL:', e.message); process.exit(1); });
