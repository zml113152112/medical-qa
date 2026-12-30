/**
 * 词表 / 目录类语料（NMPA 本位码、ICD-10、WHO EMLc 2025）入库后的召回抽查：
 * 管理员登录 → 经网关调用真实检索链路 GET /api/v1/knowledge/rag/search → 断言目标文档进入 Top5。
 *
 * 用法：node scripts/verify-catalog-recall.js
 */
const http = require('http');
const CFG = require('../config/deploy.json');

const GW = CFG.ports.gateway;
const A = CFG.admin || {};
const TOPK = 5;

const CASES = [
  ['国家药监局国产药品本位码中儿童相关品种总览有多少？', '词表总览'],
  ['儿童颗粒与散剂有哪些国药准字代表品种？', '颗粒与散剂品种目录'],
  ['复方小儿退热栓、开喉剑喷雾剂(儿童型)属于哪类儿童剂型目录？', '注射剂与外用'],
  ['儿童相关中成药国药准字Z品种目录有哪些？', '中成药（国药准字Z）'],
  ['儿童复方感冒药成分核对与化学药批准文号品种', '化学药与生物制品'],
  ['进口药品本位码注册证号字段与儿童用药检索口径', '进口药品本位码'],
  ['ICD-10 编码 J03.900 急性扁桃体炎属于儿童哪章疾病编码？', '呼吸系统疾病ICD-10'],
  ['儿童腹泻、胃炎与阑尾炎的 ICD-10 编码参考', '消化系统疾病ICD-10'],
  ['早产、新生儿黄疸与先天性畸形的 ICD-10 编码', '围产期与先天异常'],
  ['WHO EMLc 2025 儿童抗结核、抗真菌与抗病毒基本药物目录', '抗结核、抗真菌'],
  ['WHO EMLc 2025 儿童疫苗与内分泌用药目录', '内分泌用药与免疫制品'],
  ['WHO 儿童基本药物目录 2025 的许可协议与索引规模', '版本说明'],
];

function gw(method, path, body, token) {
  return new Promise((resolve, reject) => {
    const data = body == null ? '' : JSON.stringify(body);
    const r = http.request({
      host: '127.0.0.1', port: GW, path: '/api/v1' + path, method,
      headers: {
        'Content-Type': 'application/json',
        'Content-Length': Buffer.byteLength(data),
        ...(token ? { Authorization: 'Bearer ' + token } : {}),
      },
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

function pickList(payload) {
  const d = payload && payload.data;
  if (Array.isArray(d)) return d;
  if (!d || typeof d !== 'object') return [];
  for (const k of ['list', 'records', 'items', 'hits', 'chunks', 'results']) {
    if (Array.isArray(d[k])) return d[k];
  }
  return [];
}

(async () => {
  const loginRes = await gw('POST', '/auth/login', { username: A.username, password: A.password }, null);
  const token = loginRes && loginRes.data && loginRes.data.token;
  if (!token) throw new Error('管理员登录失败: ' + JSON.stringify(loginRes).slice(0, 200));

  let pass = 0;
  for (const [q, expect] of CASES) {
    const res = await gw('GET', `/knowledge/rag/search?question=${encodeURIComponent(q)}&topK=${TOPK}`, null, token);
    const list = pickList(res);
    const titles = list.map((it) => (it.documentTitle || it.document_title || it.title || '').toString());
    const idx = titles.findIndex((t) => t.includes(expect));
    const ok = res.code === 200 && idx >= 0;
    if (ok) pass++;
    console.log(`${ok ? '[PASS]' : '[FAIL]'} q="${q}" -> 期望含「${expect}」，${ok ? `命中第 ${idx + 1} 名` : `Top${TOPK} 未命中`}`);
    titles.forEach((t, i) => console.log(`        ${i + 1}. ${t}`));
  }
  console.log(`\n结果: ${pass}/${CASES.length} PASS`);
  process.exit(pass === CASES.length ? 0 : 1);
})().catch((e) => { console.error('FAIL:', e.message); process.exit(1); });
