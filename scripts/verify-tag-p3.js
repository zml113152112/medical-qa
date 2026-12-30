/**
 * 标签 P3（极端规模兜底）线上验收：
 *   1) GET /knowledge/tag/stats 权限、字段与 DB 一致性、hotLimit 上限、热度计数准确性
 *   2) PUT /knowledge/document/{id}/tags 单篇标签上限校验与去重，测试后完整恢复
 *   3) 管理端虚拟表格新构建产物可访问
 *
 * 用法：node scripts/verify-tag-p3.js
 */
const http = require('node:http');
const { Client } = require('./node_modules/pg');
const CFG = require('../config/deploy.json');

const GW = CFG.ports.gateway;
const A = CFG.admin;
let pass = 0;
let fail = 0;
function check(name, ok, detail) {
  if (ok) { pass++; console.log(`[PASS] ${name}`); }
  else { fail++; console.log(`[FAIL] ${name}${detail === undefined ? '' : ' → ' + JSON.stringify(detail)}`); }
}
function gw(method, p, body, token) {
  return new Promise((resolve, reject) => {
    const data = body == null ? '' : JSON.stringify(body);
    const r = http.request({
      host: '127.0.0.1', port: GW, path: '/api/v1' + p, method,
      headers: {
        'Content-Type': 'application/json',
        'Content-Length': Buffer.byteLength(data),
        ...(token ? { Authorization: 'Bearer ' + token } : {}),
      },
    }, (x) => {
      let d = '';
      x.on('data', (c) => (d += c));
      x.on('end', () => { try { resolve(JSON.parse(d)); } catch (e) { reject(new Error('bad json: ' + d.slice(0, 300))); } });
    });
    r.on('error', reject);
    if (data) r.write(data);
    r.end();
  });
}
function fetchText(url) {
  return new Promise((resolve, reject) => {
    http.get(url, (x) => {
      let d = '';
      x.on('data', (c) => (d += c));
      x.on('end', () => resolve({ status: x.statusCode, body: d }));
    }).on('error', reject);
  });
}

async function main() {
  const db = new Client(CFG.database);
  await db.connect();
  let testDocId = null;
  let originalTagIds = [];
  let auditMaxBefore = '0';
  try {
    const anon = await gw('GET', '/knowledge/tag/stats');
    check('匿名访问 /tag/stats 被鉴权拦截', anon.httpCode === 401, anon);

    const login = await gw('POST', '/auth/login', { username: A.username, password: A.password });
    const token = login.data && login.data.token;
    check('管理员登录成功', !!token, login);
    if (!token) return;

    const res = await gw('GET', '/knowledge/tag/stats?hotLimit=5', null, token);
    const s = res.data;
    check('容量统计接口返回 200 且字段齐全',
      res.code === 200 && s && ['totalTags', 'autoTags', 'manualTags', 'orphanAutoTags',
        'taggedDocuments', 'totalRelations', 'maxTagsPerDocument', 'maxDocumentTags',
        'capacityLevel', 'alerts', 'hotTags'].every(k => k in s), s);
    if (s) {
      const dbTotal = (await db.query('SELECT count(*)::int AS n FROM medical_tag')).rows[0].n;
      const dbAuto = (await db.query("SELECT count(*)::int AS n FROM medical_tag WHERE tag_code LIKE 'COLLECT_%'")).rows[0].n;
      const dbOrphan = (await db.query("SELECT count(*)::int AS n FROM medical_tag t WHERE t.tag_code LIKE 'COLLECT_%' AND NOT EXISTS (SELECT 1 FROM medical_document_tag dt WHERE dt.tag_id=t.id)")).rows[0].n;
      const dbRel = (await db.query('SELECT count(*)::int AS n FROM medical_document_tag')).rows[0].n;
      check('容量指标与数据库一致',
        s.totalTags === dbTotal && s.autoTags === dbAuto && s.orphanAutoTags === dbOrphan
          && s.totalRelations === dbRel && s.manualTags === dbTotal - dbAuto,
        { api: { total: s.totalTags, auto: s.autoTags, orphan: s.orphanAutoTags, rel: s.totalRelations },
          db: { total: dbTotal, auto: dbAuto, orphan: dbOrphan, rel: dbRel } });
      check('热度 Top 5 条数与 refCount 正确', s.hotTags.length === 5 && s.hotTags[0].refCount >= s.hotTags[1].refCount, s.hotTags);
      const top = s.hotTags[0];
      const dbRef = (await db.query('SELECT count(*)::int AS n FROM medical_document_tag WHERE tag_id=$1', [top.tagId])).rows[0].n;
      check('首条热度计数与数据库一致', top.refCount === dbRef, { api: top.refCount, db: dbRef });
      check('当前容量状态为 NORMAL 且无告警', s.capacityLevel === 'NORMAL' && s.alerts.length === 0,
        { level: s.capacityLevel, alerts: s.alerts });
    }

    const capped = await gw('GET', '/knowledge/tag/stats?hotLimit=999', null, token);
    check('hotLimit 上限截断为 50', capped.code === 200 && capped.data.hotTags.length <= 50, capped.data && capped.data.hotTags.length);
    const three = await gw('GET', '/knowledge/tag/stats?hotLimit=3', null, token);
    check('hotLimit=3 精确返回 3 条', three.code === 200 && three.data.hotTags.length === 3, three.data && three.data.hotTags.length);

    // 单篇文档标签上限与去重（选一篇待审 DRAFT 文档，用完恢复）
    const docRes = await db.query("SELECT id FROM medical_document WHERE status='DRAFT' AND review_status='PENDING' ORDER BY id LIMIT 1");
    testDocId = docRes.rowCount ? String(docRes.rows[0].id) : null;
    const tagPool = (await db.query('SELECT id FROM medical_tag ORDER BY id LIMIT 25')).rows.map(r => String(r.id));
    check('找到未发布文档与标签池用于上限验证', !!testDocId && tagPool.length >= 21, { testDocId, pool: tagPool.length });
    if (testDocId && tagPool.length >= 21) {
      const orig = await db.query('SELECT tag_id FROM medical_document_tag WHERE document_id=$1 ORDER BY tag_id', [testDocId]);
      originalTagIds = orig.rows.map(r => String(r.tag_id));
      auditMaxBefore = (await db.query("SELECT COALESCE(MAX(id),0)::text AS m FROM sys_audit_log WHERE operation='DOCUMENT_SET_TAGS'")).rows[0].m;

      const tooMany = await gw('PUT', `/knowledge/document/${testDocId}/tags`, { tagIds: tagPool.slice(0, 21) }, token);
      check('超过上限（21 > 20）被拒绝且给出可读原因',
        tooMany.code !== 200 && JSON.stringify(tooMany).includes('不能超过 20'), tooMany);

      const apiMax = (await gw('GET', '/knowledge/tag/stats', null, token)).data.maxDocumentTags;
      const dup = await gw('PUT', `/knowledge/document/${testDocId}/tags`,
        { tagIds: [...tagPool.slice(0, apiMax), tagPool[0]] }, token);
      const afterDedup = await db.query('SELECT count(*)::int AS n FROM medical_document_tag WHERE document_id=$1', [testDocId]);
      check('含重复 ID 的 20 个标签被去重并正常保存',
        dup.code === 200 && afterDedup.rows[0].n === apiMax, { dup, count: afterDedup.rows[0].n });
    }

    // 管理端新构建产物
    const adminIndex = await fetchText('http://127.0.0.1:5173/');
    const m = /src="\/assets\/(index-[^"]+\.js)"/.exec(adminIndex.body || '');
    check('管理端首页引用新构建入口', adminIndex.status === 200 && !!m, m && m[1]);
    const tagChunk = await fetchText('http://127.0.0.1:5173/assets/TagView-BlBgWx6_.js');
    check('虚拟表格 TagView chunk 可访问且含虚拟滚动实现',
      tagChunk.status === 200 && tagChunk.body.includes('mqa-virtual-wrap')
        && tagChunk.body.includes('虚拟滚动') && tagChunk.body.includes('虚拟表格'),
      tagChunk.status);
  } finally {
    if (testDocId) {
      await db.query('DELETE FROM medical_document_tag WHERE document_id=$1', [testDocId]);
      if (originalTagIds.length) {
        // medical_document_tag.id 由应用侧雪花算法生成，无数据库默认值；用 max(id)+row_number() 补齐
        await db.query(`
          INSERT INTO medical_document_tag (id, document_id, tag_id, create_time)
          SELECT (SELECT COALESCE(MAX(id), 0) FROM medical_document_tag) + row_number() OVER (ORDER BY x.tag_id),
                 $1, x.tag_id, now()
          FROM unnest($2::bigint[]) AS x(tag_id)
        `, [testDocId, originalTagIds]);
      }
      await db.query("DELETE FROM sys_audit_log WHERE operation='DOCUMENT_SET_TAGS' AND target_id=$1 AND id > $2",
        [testDocId, auditMaxBefore]);
    }
    await db.end();
  }
  console.log(`\n结果: ${pass} PASS / ${fail} FAIL`);
  if (fail > 0) process.exitCode = 1;
}
main().catch(e => { console.error('FAIL:', e); process.exitCode = 1; });
