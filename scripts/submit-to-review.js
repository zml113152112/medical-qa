/**
 * 将已发布的采集/入库文档重新提交至审核中心（待审列表）：
 *   medical_document: review_status='PENDING', status='DRAFT'，清空 review_by/review_time/review_opinion
 *   保留切片、向量、版本与历史审核记录（medical_document_review 由后续 review() 追加）
 *
 * 用法：
 *   node scripts/submit-to-review.js [--scope fda2|fda|pediatric|collector|all] [--title-like <模式>] [--ids <id1,id2>] [--apply] [--note <说明>]
 *   node scripts/submit-to-review.js --restore data/backups/review-submit-<ts>.json [--apply]   # 回退：恢复为 PUBLISHED+APPROVED 并重建 ES
 *   默认仅预演（dry-run）；加 --apply 才执行，执行前自动写备份 JSON。
 *
 * 依赖配置：config/deploy.json 的 database 与 gateway/admin
 * 说明：
 *   - 待审条件与 DocumentService.reviewTodo 一致：parse_status=PARSED 且 review_status=PENDING 且 status<>'PUBLISHED' 且 chunk_count>0。
 *   - 下架由 v_rag_eligible_chunks 白名单（review_status=APPROVED 且 status=PUBLISHED）实现，提交后即从检索中隐去；
 *     执行后会调用 POST /api/v1/knowledge/rag/es/compensate 清理 ES 冗余副本（否则 5 分钟内定时补偿也会清理）。
 *   - 审核通过后由管理员调用 POST /api/v1/knowledge/document/{id}/publish 重新发布并刷新 ES。
 */
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { Client } = require('./node_modules/pg');
const CFG = require('../config/deploy.json');
const DB = CFG.database;

const args = process.argv.slice(2);
const has = (k) => args.includes(k);
const val = (k, d) => { const i = args.indexOf(k); return i >= 0 && args[i + 1] ? args[i + 1] : d; };
const SCOPE = val('--scope', 'fda2');
const APPLY = has('--apply');
const TITLE_LIKE = val('--title-like', null);
const IDS = val('--ids', null);
const NOTE = val('--note', '批量重新提交审核');
const RESTORE = val('--restore', null);

const ROOT = 'D:/medical-qa';
const fda2Corpus = JSON.parse(fs.readFileSync(path.join(ROOT, 'data/collector/corpus/pediatric-fda-drugs-2-2026-12-26.json'), 'utf8'));
const fda2Urls = fda2Corpus.map(x => x.sourceUrl);

function buildWhere(params) {
  const where = [];
  const add = (sql, v) => { params.push(v); return sql.replace('?', '$' + params.length); };
  if (IDS) {
    const ids = IDS.split(',').map(s => s.trim()).filter(Boolean);
    where.push(add('id = ANY(?::bigint[])', ids));
  } else if (TITLE_LIKE) {
    where.push(add('title ILIKE ?', TITLE_LIKE));
  } else if (SCOPE === 'fda2') {
    where.push(add('source_url = ANY(?::text[])', fda2Urls));
  } else if (SCOPE === 'fda') {
    where.push("title LIKE '%（FDA说明书儿童用药要点）%'");
  } else if (SCOPE === 'pediatric') {
    where.push("created_by = 'collector' AND (source_url IS NULL OR source_url NOT LIKE 'collector://catalog/%')");
  } else if (SCOPE === 'collector') {
    where.push("created_by = 'collector'");
  } else if (SCOPE === 'all') {
    where.push('1=1');
  } else {
    throw new Error('未知 scope: ' + SCOPE + '（可用 fda2|fda|pediatric|collector|all）');
  }
  return where.join(' AND ');
}

function gw(method, p, body, token) {
  return new Promise((resolve, reject) => {
    const data = body == null ? '' : JSON.stringify(body);
    const r = http.request({
      host: '127.0.0.1', port: CFG.ports.gateway, path: '/api/v1' + p, method,
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data), ...(token ? { Authorization: 'Bearer ' + token } : {}) },
    }, x => { let d = ''; x.on('data', c => d += c); x.on('end', () => { try { resolve(JSON.parse(d)); } catch (e) { reject(new Error('bad json: ' + d.slice(0, 200))); } }); });
    r.on('error', reject); if (data) r.write(data); r.end();
  });
}

async function main() {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user, password: DB.password, database: DB.name });
  await c.connect();

  if (RESTORE) {
    const bk = JSON.parse(fs.readFileSync(RESTORE, 'utf8'));
    const ids = bk.docs.map(x => String(x.id));
    const cur = await c.query("SELECT status, review_status, count(*)::int n FROM medical_document WHERE id = ANY($1::bigint[]) GROUP BY 1,2 ORDER BY 3 DESC", [ids]);
    console.log(`restore 备份=${RESTORE} 文档=${ids.length} 当前状态: ` + JSON.stringify(cur.rows));
    if (!APPLY) { console.log('\n[dry-run] 加 --apply 恢复为 PUBLISHED+APPROVED 并重建 ES。'); await c.end(); return; }
    await c.query('BEGIN');
    let restored = 0;
    try {
      const upd = await c.query(
        `UPDATE medical_document
         SET status='PUBLISHED', review_status='APPROVED', review_by='review_import_restore', review_time=now(),
             review_opinion='恢复至提交审核前的已发布状态', updated_by='review_import_restore', update_time=now()
         WHERE id = ANY($1::bigint[]) AND review_status='PENDING' AND status='DRAFT'
         RETURNING id`, [ids]);
      restored = upd.rowCount;
      const auditId = String(BigInt(Date.now()) * 1000000n + BigInt(Math.floor(Math.random() * 100000)));
      await c.query(
        `INSERT INTO sys_audit_log (id, operator, operation, target_type, target_id, detail, ip, create_time)
         VALUES ($1, 'review_import_restore', 'DOCUMENT_RESTORE_PUBLISHED', 'DOCUMENT', NULL, $2, NULL, now())`,
        [auditId, `restore backup=${path.basename(RESTORE)}; restored=${restored}`]);
      await c.query('COMMIT');
      console.log(`已恢复发表状态: ${restored} 篇`);
    } catch (e) { await c.query('ROLLBACK'); throw e; }
    await c.end();
    try {
      const login = await gw('POST', '/auth/login', { username: (CFG.admin || {}).username, password: (CFG.admin || {}).password });
      const token = login && login.data && login.data.token;
      if (token) {
        const r = await gw('POST', '/knowledge/rag/es/reindex', {}, token);
        console.log('ES reindex:', JSON.stringify(r && r.data ? r.data : r).slice(0, 300));
      } else console.log('ES reindex 跳过：管理员登录失败');
    } catch (e) { console.log('ES reindex 调用失败:', e.message); }
    return;
  }

  const params = [];
  const where = buildWhere(params);
  const q = `SELECT id, title, status, review_status, parse_status, chunk_count, created_by, source_url
             FROM medical_document WHERE ${where} ORDER BY id`;
  const sel = await c.query(q, params);
  const rows = sel.rows;
  const eligible = rows.filter(r => r.parse_status === 'PARSED' && r.chunk_count > 0 && r.review_status !== 'PENDING' && r.status === 'PUBLISHED' && r.review_status === 'APPROVED');
  const alreadyPending = rows.filter(r => r.review_status === 'PENDING');
  const other = rows.filter(r => !eligible.includes(r) && r.review_status !== 'PENDING');

  console.log(`scope=${SCOPE}${TITLE_LIKE ? ' titleLike=' + TITLE_LIKE : ''}${IDS ? ' ids=' + IDS.split(',').length : ''} | 命中 ${rows.length} 篇`);
  const dist = rows.reduce((m, r) => { const k = `${r.status}/${r.review_status}/${r.parse_status}/chunk${r.chunk_count}`; m[k] = (m[k] || 0) + 1; return m; }, {});
  console.log('当前状态分布:', JSON.stringify(dist));
  console.log(`可提交（PUBLISHED+APPROVED+PARSED+有切片）: ${eligible.length} | 已是 PENDING: ${alreadyPending.length} | 不符合条件: ${other.length}`);
  if (other.length) {
    console.log('不符合条件的样例:', other.slice(0, 10).map(r => `${r.id} ${r.status}/${r.review_status}/${r.parse_status} ${r.title}`).join(' | '));
  }

  if (!APPLY) {
    console.log('\n[dry-run] 未做任何改动。确认后加 --apply 执行。');
    console.log('执行后将变为: review_status=PENDING, status=DRAFT（保留切片/向量/历史审核记录），并触发 ES 补偿清理。');
    if (eligible.length) console.log('待提交样例: ' + eligible.slice(0, 5).map(r => r.id + ' ' + r.title).join(' | '));
    await c.end();
    return;
  }

  if (!eligible.length) { console.log('没有可提交文档。'); await c.end(); return; }

  const ts = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  const backupPath = path.join(ROOT, 'data/backups', `review-submit-${ts}.json`);
  fs.mkdirSync(path.dirname(backupPath), { recursive: true });
  fs.writeFileSync(backupPath, JSON.stringify({
    createdAt: new Date().toISOString(), scope: SCOPE, titleLike: TITLE_LIKE, ids: IDS, note: NOTE,
    count: eligible.length,
    docs: eligible.map(r => ({ id: String(r.id), title: r.title, status: r.status, review_status: r.review_status, source_url: r.source_url })),
  }, null, 2));
  console.log('\n已写备份: ' + backupPath);

  const idList = eligible.map(r => String(r.id));
  await c.query('BEGIN');
  try {
    const upd = await c.query(
      `UPDATE medical_document
       SET review_status='PENDING', status='DRAFT', review_by=NULL, review_time=NULL, review_opinion=NULL,
           updated_by=$2, update_time=now()
       WHERE id = ANY($1::bigint[]) AND review_status='APPROVED' AND status='PUBLISHED'
       RETURNING id`, [idList, 'review_import']);
    const auditId = String(BigInt(Date.now()) * 1000000n + BigInt(Math.floor(Math.random() * 100000)));
    await c.query(
      `INSERT INTO sys_audit_log (id, operator, operation, target_type, target_id, detail, ip, create_time)
       VALUES ($1, 'review_import', 'DOCUMENT_SUBMIT_REVIEW', 'DOCUMENT', NULL, $2, NULL, now())`,
      [auditId, `scope=${SCOPE}; count=${upd.rowCount}; note=${NOTE}; backup=${path.basename(backupPath)}; ids=${idList.slice(0, 8).join(',')}${idList.length > 8 ? '...' : ''}`]);
    await c.query('COMMIT');
    console.log(`已提交审核: ${upd.rowCount} 篇（review_status=PENDING, status=DRAFT）`);
  } catch (e) {
    await c.query('ROLLBACK');
    throw e;
  }
  await c.end();

  // 清理 ES 中不再满足检索白名单的副本（否则 5 分钟内定时补偿也会清理）
  try {
    const login = await gw('POST', '/auth/login', { username: (CFG.admin || {}).username, password: (CFG.admin || {}).password });
    const token = login && login.data && login.data.token;
    if (token) {
      const r = await gw('POST', '/knowledge/rag/es/compensate', {}, token);
      console.log('ES compensate:', JSON.stringify(r && r.data ? r.data : r).slice(0, 300));
    } else console.log('ES compensate 跳过：管理员登录失败');
  } catch (e) { console.log('ES compensate 调用失败（5 分钟定时补偿仍会生效）:', e.message); }
  console.log('\n下一步：');
  console.log('1) AI 审核员账号登录（ai_reviewer）→ GET /api/v1/knowledge/review/todo 拉取待审列表');
  console.log('2) 逐篇 POST /api/v1/knowledge/document/{id}/review {"result":"APPROVED","opinion":"..."} （驳回需填意见）');
  console.log('3) 管理员对审核通过文档 POST /api/v1/knowledge/document/{id}/publish 重新发布（触发 ES 刷新，恢复可检索）');
}

main().catch(e => { console.error('FAIL:', e.message); process.exit(1); });
