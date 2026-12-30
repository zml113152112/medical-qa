/**
 * 搜索事件 + 平台操作日志 ES 落库线上验收（不写 PostgreSQL）。
 * 校验：模板/别名隔离、零命中/有命中/敏感词脱敏、search-gaps 聚合、采集草稿、
 *       操作日志切 ES 且 PG 零新增、管理端新页面资源。
 * 用法：node scripts/verify-event-logging.js
 */
'use strict';

const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { Client } = require('./node_modules/pg');
const CFG = require('../config/deploy.json');

const GW = CFG.ports.gateway;
const ES = 'http://127.0.0.1:9200';
const TOKEN_SUFFIX = Date.now().toString(36);
let pass = 0, fail = 0;

function check(name, ok, detail) {
  if (ok) { pass++; console.log(`[PASS] ${name}`); }
  else { fail++; console.log(`[FAIL] ${name}${detail === undefined ? '' : ' → ' + JSON.stringify(detail)}`); }
}
function sleep(ms) { return new Promise(r => setTimeout(r, ms)); }
function gw(method, p, body, token) {
  return new Promise((resolve, reject) => {
    const d = body == null ? '' : JSON.stringify(body);
    const r = http.request({
      host: '127.0.0.1', port: GW, path: '/api/v1' + p, method,
      headers: {
        'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(d),
        ...(token ? { Authorization: 'Bearer ' + token } : {}),
        'X-Client-Source': 'verify-script'
      }
    }, x => {
      let s = '';
      x.on('data', c => s += c);
      x.on('end', () => { try { resolve({ httpCode: x.statusCode, ...JSON.parse(s) }); } catch { resolve({ httpCode: x.statusCode, raw: s }); } });
    });
    r.on('error', reject);
    if (d) r.write(d);
    r.end();
  });
}
async function es(method, uri, body) {
  const res = await fetch(ES + uri, {
    method,
    headers: body == null ? {} : { 'Content-Type': 'application/json' },
    body: body == null ? undefined : JSON.stringify(body)
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = text; }
  return { status: res.status, body: json };
}
async function esSearch(alias, dsl) {
  const r = await es('POST', `/${alias}/_search`, dsl);
  return (r.body.hits?.hits || []).map(h => h._source);
}

async function main() {
  const db = new Client(CFG.database);
  await db.connect();
  const zeroKeyword = `zzz-无结果探针-${TOKEN_SUFFIX}`;
  const sensitiveKeyword = `隐私探针 13800138000 ${TOKEN_SUFFIX}`;
  let draftFile = null;
  let tempTagId = null;
  let token = null;
  try {
    // 0. 模板与别名隔离
    const tpl1 = await es('GET', '/_index_template/medical_search_events_template');
    const tpl2 = await es('GET', '/_index_template/medical_audit_events_template');
    check('两套 ES 事件模板已注册',
      tpl1.status === 200 && tpl2.status === 200
      && (tpl1.body.index_templates || []).length === 1
      && (tpl2.body.index_templates || []).length === 1,
      [tpl1.status, tpl2.status]);
    const aliases = await es('GET', '/_cat/aliases/medical_*_read,medical_*_write?format=json');
    const aliasNames = (aliases.body || []).map(a => a.alias);
    check('读写别名齐全且与 medical_chunk_read 隔离',
      ['medical_search_event_read', 'medical_search_event_write', 'medical_audit_event_read', 'medical_audit_event_write', 'medical_chunk_read']
        .every(a => aliasNames.includes(a)), aliasNames);

    const pgAuditBefore = Number((await db.query('SELECT count(*) FROM sys_audit_log')).rows[0].count);
    const esSearchBefore = Number((await es('GET', '/medical_search_event_read/_count')).body.count);
    const esAuditBefore = Number((await es('GET', '/medical_audit_event_read/_count')).body.count);

    // 1. 搜索事件：零命中 + 有命中 + 敏感词脱敏
    const zero = await gw('GET', `/knowledge/public/search?keyword=${encodeURIComponent(zeroKeyword)}&pageNum=1&pageSize=10`);
    check('零命中关键词搜索返回 200 / total=0', zero.httpCode === 200 && zero.data?.total === 0, zero);
    const hit = await gw('GET', '/knowledge/public/search?keyword=' + encodeURIComponent('高血压') + '&pageNum=1&pageSize=2');
    check('有命中关键词搜索正常', hit.httpCode === 200 && hit.data?.total > 0, { total: hit.data?.total });
    const sensitive = await gw('GET', `/knowledge/public/search?keyword=${encodeURIComponent(sensitiveKeyword)}&pageNum=1&pageSize=10`);
    check('含手机号关键词搜索返回正常', sensitive.httpCode === 200, sensitive);
    await sleep(2200);

    await es('POST', '/medical_search_event_write/_refresh');
    const zeroDocs = await esSearch('medical_search_event_read', {
      size: 10, query: { term: { keyword_clean: zeroKeyword.toLowerCase() } }
    });
    check('零命中搜索事件已入 ES（zero_hit=true）',
      zeroDocs.length >= 1 && zeroDocs[0].zero_hit === true && zeroDocs[0].hit_count === 0,
      zeroDocs[0]);
    check('搜索事件含匿名哈希与来源、不含明文 IP',
      zeroDocs[0]?.source === 'verify-script' && typeof zeroDocs[0]?.user_key === 'string'
      && typeof zeroDocs[0]?.client_ip_hash === 'string' && !zeroDocs[0]?.client_ip,
      zeroDocs[0]);

    const hitDocs = await esSearch('medical_search_event_read', {
      size: 10, query: { bool: { must: [{ term: { keyword_clean: '高血压' } }, { term: { zero_hit: false } }] } },
      sort: [{ '@timestamp': 'desc' }]
    });
    check('有命中搜索事件已入 ES（zero_hit=false, hit_count>0）',
      hitDocs.length >= 1 && hitDocs[0].hit_count > 0, hitDocs[0]);

    const sensDocs = await esSearch('medical_search_event_read', {
      size: 10, query: { wildcard: { keyword_clean: `*${TOKEN_SUFFIX}*` } }
    });
    const sensDoc = sensDocs.find(d => String(d.keyword || '').includes('1**********'));
    check('敏感关键词已脱敏后写 ES',
      !!sensDoc && !JSON.stringify(sensDoc).includes('13800138000'), sensDoc);

    // 2. 后台零命中分析与采集草稿
    const anonGaps = await gw('GET', '/knowledge/analytics/search-gaps?days=1&minCount=1');
    check('匿名访问搜索空白分析被 401 拦截', anonGaps.httpCode === 401, anonGaps);
    const login = await gw('POST', '/auth/login', { username: CFG.admin.username, password: CFG.admin.password });
    token = login.data?.token;
    check('管理员登录成功', !!token, login.httpCode);
    const gaps = await gw('GET', '/knowledge/analytics/search-gaps?days=1&minCount=1&size=50', null, token);
    const gapWords = gaps.data?.zeroHitWords || [];
    check('search-gaps 聚合出零命中探针词',
      gaps.httpCode === 200 && gapWords.some(w => w.keyword === zeroKeyword),
      { total: gaps.data?.totalSearches, zero: gaps.data?.zeroHitSearches, top: gapWords.slice(0, 3) });

    const draft = await gw('POST', '/knowledge/analytics/search-gap/draft',
      { keyword: zeroKeyword, categoryType: 'DISEASE' }, token);
    // 服务端返回容器内路径 /app/data/collector/suggestions/*.md，映射到宿主机挂载目录
    const draftHostFile = draft.data?.file
      ? path.join(__dirname, '..', 'data/collector/suggestions', path.basename(draft.data.file)) : null;
    draftFile = draftHostFile;
    check('生成采集建议草稿（仅 suggestions 目录，不自动发布）',
      draft.httpCode === 200 && draft.data?.status === 'DRAFT_PENDING_REVIEW'
      && !!draftHostFile && fs.existsSync(draftHostFile),
      { status: draft.data?.status, file: draft.data?.file, hostFile: draftHostFile });

    // 3. 操作日志切 ES，PG 零新增
    const tagName = '事件验收临时标签-' + TOKEN_SUFFIX;
    const tagCode = 'MANUAL_EVENT_VERIFY_' + TOKEN_SUFFIX.toUpperCase();
    const created = await gw('POST', '/knowledge/tag', { tagName, tagCode }, token);
    check('创建临时标签触发平台操作', created.httpCode === 200 && !!created.data?.id, created);
    tempTagId = created.data?.id || null;
    await sleep(2200);
    await es('POST', '/medical_audit_event_write/_refresh');

    const auditDocs = await esSearch('medical_audit_event_read', {
      size: 20, query: { term: { operation: 'TAG_CREATE' } }, sort: [{ '@timestamp': 'desc' }]
    });
    check('TAG_CREATE 操作日志落入 ES 独立索引',
      auditDocs.some(d => String(d.detail_masked || '').includes(tagCode)), auditDocs[0]);
    const pgAuditAfter = Number((await db.query('SELECT count(*) FROM sys_audit_log')).rows[0].count);
    check('PG sys_audit_log 无新增记录（操作日志不再落 PG）',
      pgAuditAfter === pgAuditBefore, { before: pgAuditBefore, after: pgAuditAfter });
    const esAuditAfter = Number((await es('GET', '/medical_audit_event_read/_count')).body.count);
    check('ES 操作日志索引计数增长', esAuditAfter > esAuditBefore, { before: esAuditBefore, after: esAuditAfter });

    const page = await gw('GET', '/knowledge/audit/event-page?pageNum=1&pageSize=10', null, token);
    check('ES 操作日志分页接口返回记录',
      page.httpCode === 200 && (page.data?.records || []).length > 0 && page.data.total > 0,
      { total: page.data?.total });
    const pgPage = await gw('GET', '/knowledge/audit-log/page?pageNum=1&pageSize=5', null, token);
    check('PG 历史归档接口仍可只读查询', pgPage.httpCode === 200 && pgPage.data?.total === pgAuditAfter,
      { pgTotal: pgPage.data?.total, dbTotal: pgAuditAfter });

    const esSearchAfter = Number((await es('GET', '/medical_search_event_read/_count')).body.count);
    check('搜索事件计数增长', esSearchAfter > esSearchBefore, { before: esSearchBefore, after: esSearchAfter });

    // 4. 管理端新静态资源
    const idx = await fetch('http://127.0.0.1:5173/');
    const gapChunk = await fetch('http://127.0.0.1:5173/assets/SearchGapView-CSUu9oR0.js');
    check('管理端新页面资源可访问', idx.status === 200 && gapChunk.status === 200,
      { index: idx.status, gapChunk: gapChunk.status });
  } finally {
    // 清理临时标签与草稿文件；搜索探针事件按关键词清理，审计记录保留（审计不可删）
    if (token && tempTagId) await gw('DELETE', `/knowledge/tag/${tempTagId}`, null, token);
    if (draftFile && fs.existsSync(draftFile)) fs.unlinkSync(draftFile);
    for (const kw of [zeroKeyword, sensitiveKeyword]) {
      await es('POST', '/medical_search_event_write/_delete_by_query?refresh=true', {
        query: { term: { keyword_clean: kw.toLowerCase() } }
      });
    }
    await db.end();
  }
  console.log(`\n=== ES 事件落库验收 ${pass} PASS / ${fail} FAIL ===`);
  if (fail > 0) process.exit(1);
}

main().catch(e => { console.error('[FAIL]', e.message); process.exit(1); });
