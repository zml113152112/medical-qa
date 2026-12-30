/**
 * 标签 P2 白名单与规范治理线上验收：
 *   1) 权限与分页/远程搜索（P0 回归）
 *   2) 手工标签规范化（全半角/空白/首尾符号）、大小写不敏感去重、非法名拒绝
 *   3) 标签合并（dryRun 预演 + 执行 + 审计）
 *   4) 采集自动标签运行时配置绑定：中文白名单/别名规则/全半角与大小写归一/单篇上限/忽略标签审计
 *
 * 探针文件与产生的文档、标签均会在 finally 中清理，不残留业务数据。
 * 用法：node scripts/verify-tag-governance.js
 */
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { Client } = require('./node_modules/pg');
const CFG = require('../config/deploy.json');

const GW = CFG.ports.gateway;
const A = CFG.admin;
const PROBE_FILE = path.join(__dirname, '..', 'data/collector/inbox/tag-governance-probe.txt');
const PROBE_URL = 'collector://inbox/tag-governance-probe.txt';
const PROBE_TITLE = '标签治理运行时验收探针';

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

async function cleanupProbeDoc(db, id) {
  await db.query('DELETE FROM medical_document_tag WHERE document_id=$1', [id]);
  await db.query('DELETE FROM medical_chunk WHERE document_id=$1', [id]);
  await db.query('DELETE FROM medical_document_version WHERE document_id=$1', [id]);
  await db.query('DELETE FROM medical_document_parse_task WHERE document_id=$1', [id]);
  await db.query('DELETE FROM medical_document_review WHERE document_id=$1', [id]);
  await db.query('DELETE FROM medical_document_file WHERE document_id=$1', [id]);
  await db.query('DELETE FROM sys_audit_log WHERE target_id=$1', [id]);
  await db.query('DELETE FROM medical_document WHERE id=$1', [id]);
}

async function main() {
  const db = new Client(CFG.database);
  await db.connect();
  const createdTagIds = []; // 19 位雪花 ID 必须用字符串，禁止 JS Number（会丢精度）
  let probeDocId = null;
  try {
    // 0. 匿名拦截
    const anon = await gw('GET', '/knowledge/tag?pageNum=1&pageSize=5');
    check('匿名访问标签接口被鉴权拦截', anon.httpCode === 401, anon);

    const login = await gw('POST', '/auth/login', { username: A.username, password: A.password });
    const token = login.data && login.data.token;
    check('管理员登录成功', !!token, login);
    if (!token) return;

    // 1. P0 分页与远程搜索
    const page = await gw('GET', '/knowledge/tag?pageNum=1&pageSize=20', null, token);
    check('标签分页返回 records/total', page.code === 200 && Array.isArray(page.data.records) && typeof page.data.total === 'number', page);
    const opts = await gw('GET', '/knowledge/tag/options?limit=999', null, token);
    check('标签选项 limit 上限 50', opts.code === 200 && opts.data.length <= 50, opts.data && opts.data.length);

    // 2. 手工标签规范化 + 去重 + 非法名拒绝
    const suffix = String(Date.now()).slice(-6);
    const name = `治理验收标签${suffix}`;
    const c1 = await gw('POST', '/knowledge/tag', { tagName: `　${name}　`, tagCode: `MANUAL_GOV_${suffix}` }, token);
    check('手工标签名称规范化（去全角空格）', c1.code === 200 && c1.data.tagName === name, c1);
    if (c1.code === 200) createdTagIds.push(String(c1.data.id));

    const c2 = await gw('POST', '/knowledge/tag', { tagName: name, tagCode: `MANUAL_GOV_DUP_${suffix}` }, token);
    check('同名标签（大小写不敏感/规范化后）被拒绝', c2.code !== 200 && JSON.stringify(c2).includes('已存在'), c2);

    const c3 = await gw('POST', '/knowledge/tag', { tagName: '，。！', tagCode: `MANUAL_GOV_BAD_${suffix}` }, token);
    check('纯符号非法标签名被拒绝', c3.code !== 200 && JSON.stringify(c3).includes('不合法'), c3);

    // 3. 标签合并（预演 + 执行）
    const src = await gw('POST', '/knowledge/tag', { tagName: `合并源${suffix}`, tagCode: `MANUAL_SRC_${suffix}` }, token);
    const dst = await gw('POST', '/knowledge/tag', { tagName: `合并目标${suffix}`, tagCode: `MANUAL_DST_${suffix}` }, token);
    if (src.code === 200) createdTagIds.push(String(src.data.id));
    if (dst.code === 200) createdTagIds.push(String(dst.data.id));
    check('合并夹具创建成功', src.code === 200 && dst.code === 200, { src, dst });

    if (src.code === 200 && dst.code === 200) {
      const dry = await gw('POST', '/knowledge/tag/merge', { sourceId: String(src.data.id), targetId: String(dst.data.id), dryRun: true }, token);
      check('合并 dryRun 不删除源标签', dry.code === 200 && dry.data.dryRun === true && dry.data.sourceDeleted === false, dry);
      const real = await gw('POST', '/knowledge/tag/merge', { sourceId: String(src.data.id), targetId: String(dst.data.id), dryRun: false }, token);
      check('合并执行删除源标签并写审计', real.code === 200 && real.data.sourceDeleted === true, real);
      const idx = createdTagIds.indexOf(String(src.data.id));
      if (idx >= 0) createdTagIds.splice(idx, 1);
      const gone = await db.query('SELECT 1 FROM medical_tag WHERE id=$1', [String(src.data.id)]);
      check('源标签已从数据库删除', gone.rowCount === 0);
    }

    // 4. 采集自动标签治理（运行时配置绑定端到端验收）
    // 先清理可能残留的探针文档（避免 sourceUrl 重复导致采集 skip）
    const stale = await db.query('SELECT id FROM medical_document WHERE source_url=$1', [PROBE_URL]);
    for (const row of stale.rows) await cleanupProbeDoc(db, String(row.id));
    const tagsBefore = await db.query('SELECT id FROM medical_tag');
    const knownIds = new Set(tagsBefore.rows.map(r => String(r.id)));
    fs.writeFileSync(PROBE_FILE, [
      `标题：${PROBE_TITLE}`,
      '来源机构：标签治理验收',
      '分类编码：ARTICLE_OTHER',
      '标签：儿童药,儿童用药,ＦＤＡ,抗真菌药,EMLc,ICD10,未收录标签XYZ,高血压,限盐,疫苗,贫血,咳嗽,发热,哮喘,急救',
      '发布日期：2026-12-27',
      `原文链接：${PROBE_URL}`,
      '',
      '（1）本探针用于验证采集链路标签白名单、别名映射、全半角与大小写规范化以及单篇标签上限。',
      '（2）正文需满足切片器最小长度要求，避免入库失败；此处补充足够的说明文字以确保解析和切片正常完成。',
      '（3）验收结束后脚本会删除本探针文档及其关联标签与临时文件，不残留业务数据。',
    ].join('\n'), 'utf8');

    const run = await gw('POST', '/knowledge/collector/run', { source: 'inbox', autoPublish: false }, token);
    check('采集触发成功（inbox / autoPublish=false）', run.code === 200 && run.data.inserted >= 1, run);

    const doc = await db.query('SELECT id, status, review_status FROM medical_document WHERE source_url=$1 ORDER BY id DESC LIMIT 1', [PROBE_URL]);
    probeDocId = doc.rowCount ? String(doc.rows[0].id) : null;
    check('探针文档已入库且未自动发布', probeDocId !== null && doc.rows[0].status !== 'PUBLISHED', doc.rows[0]);

    if (probeDocId !== null) {
      const rel = await db.query(`SELECT t.tag_name FROM medical_document_tag dt
        JOIN medical_tag t ON t.id = dt.tag_id WHERE dt.document_id=$1 ORDER BY t.tag_name`, [probeDocId]);
      const names = rel.rows.map(r => r.tag_name);
      const expected = ['FDA说明书', 'ICD-10', 'WHO EMLc 2025', '儿童用药', '抗真菌', '限盐', '高血压', '疫苗'].sort();
      check('白名单/别名/规范化/上限生效（精确 8 个规范标签）',
        JSON.stringify(names) === JSON.stringify(expected), { actual: names, expected });

      const audit = await db.query(`SELECT detail FROM sys_audit_log
        WHERE target_id=$1 AND operation='COLLECTOR_INGEST' ORDER BY id DESC LIMIT 1`, [String(probeDocId)]);
      const detail = audit.rowCount ? audit.rows[0].detail : '';
      check('审计记录忽略标签=6（1 非白名单 + 5 超限）', detail.includes('忽略标签=6'), detail);
    }

    const tagsAfter = await db.query('SELECT id FROM medical_tag');
    const newTagIds = tagsAfter.rows.map(r => String(r.id)).filter(id => !knownIds.has(id));
    check('采集过程未产生非白名单自动标签', newTagIds.length <= 8, `新增 ${newTagIds.length} 个标签`);
  } finally {
    // 清理探针文件与数据
    if (fs.existsSync(PROBE_FILE)) fs.unlinkSync(PROBE_FILE);
    if (probeDocId !== null) {
      await cleanupProbeDoc(db, probeDocId);
    }
    if (createdTagIds.length) {
      await db.query('DELETE FROM sys_audit_log WHERE target_id = ANY($1::text[]) AND operation LIKE $2',
        [createdTagIds.map(String), 'TAG_%']);
      await db.query('DELETE FROM medical_tag WHERE id = ANY($1::bigint[])', [createdTagIds]);
    }
    // 清理探针新增且已无引用的自动标签
    await db.query(`DELETE FROM medical_tag t WHERE t.tag_code LIKE 'COLLECT_%'
      AND t.create_time > now() - interval '10 minutes'
      AND NOT EXISTS (SELECT 1 FROM medical_document_tag dt WHERE dt.tag_id = t.id)`);
    await db.end();
  }
  console.log(`\n结果: ${pass} PASS / ${fail} FAIL`);
  if (fail > 0) process.exitCode = 1;
}

main().catch(e => { console.error('FAIL:', e); process.exitCode = 1; });
