/**
 * AI 初审脚本：以 AI_REVIEWER 账号（ai_reviewer）经网关读取「审核中心 → 待审列表」，
 * 按固定规则集对每篇待审文档做结构化初审，并把结论提交到 POST /api/v1/knowledge/document/{id}/review。
 *
 * 用法：
 *   node scripts/ai-review.js [--apply] [--limit N] [--ids id1,id2] [--categoryId <id>] [--user ai_reviewer] [--password <pwd>] [--out <dir>]
 *   默认仅 dry-run（不提交审核结论）；--apply 才调用审核接口。无论是否 --apply 都会写出 JSON 报告。
 *
 * 账号密码取值顺序：--password / 环境变量 REVIEWER_PASSWORD / DEFAULT_REVIEWER_PASSWORD / 本地 nacos 配置默认值。
 *
 * 规则集 ai-review-v1（阻断项任一命中 → REJECTED；仅告警 → APPROVED 并记录）：
 *   R1 解析与切片：parseStatus=PARSED、chunkCount>0，且接口取回的切片数与 chunkCount 一致
 *   R2 正文长度：切片正文合计 ≥ 200 字
 *   R3 结构：≥2 个切片带章节标识（sectionPath 或行首「一、二、三…、」）
 *   R4 可追溯：source 与 sourceUrl 非空，sourceUrl 为 http(s):// 或 collector://
 *   R5 免责声明：正文含「不构成」且含「就医」或「参考」
 *   R6 风险词（仅告警）：包治/100%治愈/无副作用/绝对安全/彻底治愈/永久根治/祖传秘方/TODO/PLACEHOLDER/NO LABEL/undefined/null
 */
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const CFG = require('../config/deploy.json');

const ROOT = 'D:/medical-qa';
const GW = CFG.ports.gateway;
const args = process.argv.slice(2);
const has = (k) => args.includes(k);
const val = (k, d) => { const i = args.indexOf(k); return i >= 0 && args[i + 1] ? args[i + 1] : d; };
const APPLY = has('--apply');
const LIMIT = parseInt(val('--limit', '0'), 10) || 0;
const IDS = val('--ids', null) ? val('--ids', null).split(',').map(s => s.trim()).filter(Boolean) : null;
const CATEGORY_ID = val('--categoryId', null);
const OUT_DIR = val('--out', path.join(ROOT, 'reports'));
const RULESET = 'ai-review-v1';

function resolveReviewerAuth() {
  let user = val('--user', process.env.REVIEWER_USERNAME || process.env.DEFAULT_REVIEWER_USERNAME || 'ai_reviewer');
  let pwd = val('--password', process.env.REVIEWER_PASSWORD || process.env.DEFAULT_REVIEWER_PASSWORD || '');
  if (!pwd) {
    for (const f of [path.join(ROOT, 'nacos-config/medical-qa-admin-service.yaml'), path.join(ROOT, 'deploy/nacos-config/medical-qa-admin-service.yaml')]) {
      try {
        const y = fs.readFileSync(f, 'utf8');
        const mu = y.match(/default-reviewer-username:\s*(\S+)/);
        if (mu && !val('--user', null)) {
          let uv = mu[1].replace(/^["']|["']$/g, '');
          const e1 = uv.match(/^\$\{[^:}]+:(.*)\}$/); if (e1) uv = e1[1];
          user = uv;
        }
        const mp = y.match(/default-reviewer-password:\s*(\S+)/);
        if (mp) {
          let pv = mp[1].replace(/^["']|["']$/g, '');
          const e2 = pv.match(/^\$\{[^:}]+:(.*)\}$/); if (e2) pv = e2[1];
          pwd = pv; break;
        }
      } catch (e) {}
    }
  }
  if (!pwd) throw new Error('找不到审核账号密码：请用 --password 或设置 REVIEWER_PASSWORD');
  return { user, pwd };
}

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
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const RISK_RE = /包治|100%治愈|有效率100%|无副作用|绝对安全|神效|立竿见影|彻底治愈|永久根治|祖传秘方|TODO|PLACEHOLDER|lorem ipsum|NO LABEL|undefined\b|\bnull\b/i;

function evaluate(detail, chunks) {
  const blocking = [], warnings = [];
  const totalChars = chunks.reduce((n, c) => n + (c.content || '').length, 0);
  const sectionChunks = chunks.filter(c => String(c.sectionPath || '').trim() || /(^|\n)[一二三四五六七八九十]+、/.test(c.content || '')).length;
  const full = chunks.map(c => c.content || '').join('\n');

  // R1
  if (detail.parseStatus !== 'PARSED') blocking.push(`R1 解析状态为 ${detail.parseStatus}`);
  if (!(detail.chunkCount > 0)) blocking.push('R1 chunkCount≤0');
  if (chunks.length === 0) blocking.push('R1 未取到切片');
  else if (detail.chunkCount && chunks.length !== detail.chunkCount) blocking.push(`R1 切片数不一致(声明 ${detail.chunkCount} / 实际 ${chunks.length})`);
  // R2
  if (totalChars < 200) blocking.push(`R2 正文过短(${totalChars}字)`);
  // R3
  if (sectionChunks < 2) blocking.push(`R3 章节标识不足(${sectionChunks}处)`);
  // R4
  if (!detail.source) blocking.push('R4 缺少来源 source');
  if (!detail.sourceUrl) blocking.push('R4 缺少原文链接 sourceUrl');
  else if (!/^(https?:\/\/|collector:\/\/)/i.test(detail.sourceUrl)) blocking.push('R4 sourceUrl 格式异常');
  if (detail.sourceUrl && /^collector:\/\//i.test(detail.sourceUrl)) warnings.push('无公开原文链接（collector:// 内部标识）');
  // R5
  if (!(full.includes('不构成') && (full.includes('就医') || full.includes('参考')))) blocking.push('R5 缺少统一免责声明');
  // R6
  const m = full.match(RISK_RE);
  if (m) warnings.push(`R6 命中风险词「${m[0]}」，建议人工复核`);

  const verdict = blocking.length ? 'REJECTED' : 'APPROVED';
  let opinion;
  if (verdict === 'REJECTED') {
    opinion = `AI 初审不通过（${RULESET}）：${blocking.join('；')}。`;
  } else {
    let host = ''; try { host = new URL(detail.sourceUrl).host; } catch (e) { host = detail.sourceUrl || ''; }
    opinion = `AI 初审通过（${RULESET}）：解析 ${detail.parseStatus}，切片 ${chunks.length}/${detail.chunkCount} 片一致，正文 ${totalChars} 字，章节标识 ${sectionChunks} 处，来源与链接可追溯（${host}），免责声明齐全。`;
    if (warnings.length) opinion += ` 提示：${warnings.join('；')}。`;
  }
  if (opinion.length > 1000) opinion = opinion.slice(0, 997) + '...';
  return { verdict, blocking, warnings, opinion, stats: { chars: totalChars, fetchedChunks: chunks.length, chunkCount: detail.chunkCount, sectionChunks } };
}

async function fetchTodo(token) {
  const all = []; let pageNum = 1;
  for (;;) {
    const q = `/knowledge/review/todo?pageNum=${pageNum}&pageSize=100${CATEGORY_ID ? '&categoryId=' + encodeURIComponent(CATEGORY_ID) : ''}`;
    const res = await gw('GET', q, null, token);
    if (!res || res.code !== 200) throw new Error('待审列表失败: ' + JSON.stringify(res).slice(0, 200));
    const d = res.data || {};
    const recs = d.records || [];
    all.push(...recs);
    const pages = d.pages || Math.ceil((d.total || 0) / 100);
    if (pageNum >= pages || recs.length === 0) break;
    pageNum++;
  }
  return all;
}

async function fetchChunks(token, id) {
  const out = []; let pageNum = 1;
  for (;;) {
    const res = await gw('GET', `/knowledge/document/${id}/chunks?pageNum=${pageNum}&pageSize=100`, null, token);
    if (!res || res.code !== 200) throw new Error('切片查询失败: ' + JSON.stringify(res).slice(0, 160));
    const d = res.data || {};
    const recs = d.records || [];
    out.push(...recs);
    const pages = d.pages || Math.ceil((d.total || 0) / 100);
    if (pageNum >= pages || recs.length === 0) break;
    pageNum++;
  }
  out.sort((a, b) => (a.chunkIndex || 0) - (b.chunkIndex || 0));
  return out;
}

(async () => {
  const t0 = Date.now();
  const auth = resolveReviewerAuth();
  const login = await gw('POST', '/auth/login', { username: auth.user, password: auth.pwd });
  const token = login && login.data && login.data.token;
  if (!token) throw new Error('审核账号登录失败: ' + JSON.stringify(login).slice(0, 200));

  let todo = await fetchTodo(token);
  if (IDS) { const set = new Set(IDS); todo = todo.filter(d => set.has(String(d.id))); }
  if (LIMIT > 0) todo = todo.slice(0, LIMIT);
  console.log(`审核账号=${auth.user} | 待审候选=${todo.length} 篇 | 模式=${APPLY ? 'APPLY（提交审核结论）' : 'dry-run（只出报告）'}`);

  const results = [];
  let approved = 0, rejected = 0, failed = 0;
  for (const item of todo) {
    const id = String(item.id);
    try {
      const dres = await gw('GET', `/knowledge/document/${id}`, null, token);
      if (!dres || dres.code !== 200) throw new Error('详情失败: ' + JSON.stringify(dres).slice(0, 160));
      const detail = dres.data || {};
      let chunks = await fetchChunks(token, id);
      let ev = evaluate(detail, chunks);
      let rechecked = false;
      if (ev.verdict === 'REJECTED') {
        // 驳回前复检一次，排除单次接口返回异常造成的误驳回
        await sleep(300);
        const d2 = await gw('GET', `/knowledge/document/${id}`, null, token);
        const c2 = await fetchChunks(token, id);
        if (d2 && d2.code === 200) { ev = evaluate(d2.data || {}, c2); rechecked = true; }
      }
      let submitted = null;
      if (APPLY) {
        const rr = await gw('POST', `/knowledge/document/${id}/review`, { result: ev.verdict, opinion: ev.opinion }, token);
        if (!rr || rr.code !== 200) throw new Error('审核提交失败: ' + JSON.stringify(rr).slice(0, 160));
        submitted = rr.data || {};
        if (ev.verdict === 'APPROVED') approved++; else rejected++;
      } else {
        if (ev.verdict === 'APPROVED') approved++; else rejected++;
      }
      results.push({ id, title: detail.title, verdict: ev.verdict, rechecked, submitted: !!submitted, opinion: ev.opinion, blocking: ev.blocking, warnings: ev.warnings, stats: ev.stats });
    } catch (e) {
      failed++;
      results.push({ id, title: item.title, verdict: 'ERROR', error: e.message });
    }
    await sleep(10);
  }

  const ts = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  fs.mkdirSync(OUT_DIR, { recursive: true });
  const reportPath = path.join(OUT_DIR, `ai-review-${APPLY ? 'apply' : 'dryrun'}-${ts}.json`);
  fs.writeFileSync(reportPath, JSON.stringify({
    at: new Date().toISOString(), ruleset: RULESET, apply: APPLY, account: auth.user,
    total: todo.length, approved, rejected, failed, durationMs: Date.now() - t0, results,
  }, null, 2));

  console.log(`结果：候选 ${todo.length} | 通过 ${approved} | 驳回 ${rejected} | 失败 ${failed} | 用时 ${Date.now() - t0}ms`);
  if (failed) console.log('失败样例：' + results.filter(r => r.verdict === 'ERROR').slice(0, 5).map(r => `${r.id} ${r.error}`).join(' | '));
  if (rejected) {
    const reasons = {};
    results.filter(r => r.verdict === 'REJECTED').forEach(r => r.blocking.forEach(b => { const k = b.split(' ')[0] + ' ' + b.split(' ').slice(1).join(' ').replace(/[（(].*$/, ''); reasons[k] = (reasons[k] || 0) + 1; }));
    console.log('驳回原因分布：' + JSON.stringify(reasons));
    console.log('驳回样例：' + results.filter(r => r.verdict === 'REJECTED').slice(0, 5).map(r => `${r.title} :: ${r.opinion}`).join(' | '));
  }
  console.log('报告：' + reportPath);
  if (!APPLY) console.log('dry-run 未提交任何审核结论；确认后加 --apply。');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error('FAIL:', e.message); process.exit(1); });
