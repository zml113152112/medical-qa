#!/usr/bin/env node
/**
 * 医疗健康知识问答系统 · 阶梯式 QPS 压测（可复跑）
 *
 * 用法（在 D:\medical-qa 下）：
 *   node scripts\benchmark-qps.js                       # 默认 read 三接口阶梯压测
 *   node scripts\benchmark-qps.js --suite=full          # 含 /ai/chat 端到端问答（会写会话）
 *   node scripts\benchmark-qps.js --steps=2,8,16,32,64 --duration=8
 *
 * 输出：reports/benchmark-<时间戳>.{json,md} + benchmark-latest.{json,md}
 */
const fs = require('fs');
const path = require('path');
const { execFile } = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'));
const API = `http://127.0.0.1:${CFG.ports.gateway || 8088}/api/v1`;
const REPORTS = path.join(ROOT, 'reports');
fs.mkdirSync(REPORTS, { recursive: true });

function arg(name, def) {
  const m = process.argv.find((a) => a.startsWith(`--${name}=`));
  return m ? m.split('=').slice(1).join('=') : def;
}
const SUITE = arg('suite', 'read');
const ONLY = arg('only', '');
const STEPS = arg('steps', '2,8,16,32,64,128').split(',').map(Number).filter((n) => n > 0);
const DURATION = Number(arg('duration', '8')) * 1000;
const TIMEOUT = Number(arg('timeout', '15000'));
const WATCH = ['medical-qa-gateway', 'medical-qa-knowledge-service', 'medical-qa-mini-service',
  'medical-qa-es', 'medical-qa-embedding', 'medical-qa-postgres', 'medical-qa-redis'];

const KEYWORDS = ['高血压', '糖尿病', '痛风', '冠心病', '哮喘', '甲状腺结节', '失眠', '叶酸',
  '心肺复苏', '血脂异常', '乙肝两对半', '幽门螺杆菌', '脂肪肝', '类风湿关节炎'];
const QUESTIONS = [
  '高血压患者每天盐摄入量应该控制在多少？',
  '痛风患者血尿酸要控制在多少？',
  '二甲双胍肾功能不全还能吃吗？',
  '2 型糖尿病的血糖控制目标是多少？',
  '房颤患者什么时候需要抗凝治疗？',
  '低密度脂蛋白胆固醇目标如何分层？',
  '成人心脏骤停时 CPR 与 AED 怎么用？',
  '幽门螺杆菌感染怎么规范根除？',
  '甲状腺结节超声分级后多久复查？',
  '失眠障碍的认知行为治疗包括哪些？',
  '儿科发热多少度需要用退热药？',
  '体检肿瘤标志物升高是不是得了癌症？',
];

const CASES = [
  { id: 'public_search', name: '公开知识搜索', group: 'read', auth: false,
    build: (i) => ({ method: 'GET', url: `/knowledge/public/search?keyword=${encodeURIComponent(KEYWORDS[i % KEYWORDS.length])}&pageSize=10` }) },
  { id: 'rag_search', name: 'ES 双路 RAG 召回', group: 'read', auth: true,
    build: (i) => ({ method: 'GET', url: `/knowledge/rag/search?question=${encodeURIComponent(QUESTIONS[i % QUESTIONS.length])}&topK=5` }) },
  { id: 'document_page', name: '管理端知识库分页', group: 'read', auth: true,
    build: (i) => ({ method: 'GET', url: `/knowledge/document/page?pageNum=${(i % 10) + 1}&pageSize=10` }) },
  { id: 'ai_chat', name: '端到端 AI 问答', group: 'chat', auth: false,
    build: (i) => ({ method: 'POST', url: '/ai/chat',
      body: JSON.stringify({ question: QUESTIONS[i % QUESTIONS.length] }) }) },
];

const activeCases = CASES.filter((c) =>
  (SUITE === 'full' || c.group === 'read') && (!ONLY || c.id === ONLY));

function percentile(arr, p) {
  if (!arr.length) return 0;
  const s = [...arr].sort((a, b) => a - b);
  const idx = Math.min(s.length - 1, Math.floor((s.length - 1) * p));
  return Math.round(s[idx] * 10) / 10;
}

function statsSnapshot() {
  return new Promise((resolve) => {
    execFile('docker', ['stats', '--no-stream', '--format', '{{.Name}}|{{.CPUPerc}}|{{.MemUsage}}'],
      { encoding: 'utf8', timeout: 15000 }, (err, stdout) => {
        const result = {};
        if (!err && stdout) {
          for (const line of stdout.trim().split('\n')) {
            const [name, cpu, mem] = line.split('|');
            if (WATCH.includes(name)) result[name] = {
              cpu: parseFloat(String(cpu).replace('%', '')) || 0,
              mem: (mem || '').split(' / ')[0].trim(),
            };
          }
        }
        resolve(result);
      });
  });
}

async function login() {
  const res = await fetch(`${API}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: CFG.admin.username, password: CFG.admin.password }),
    signal: AbortSignal.timeout(TIMEOUT),
  });
  const json = await res.json();
  if (json.code !== 200 || !json.data?.token) throw new Error('管理员登录失败: ' + JSON.stringify(json));
  return json.data.token;
}

async function oneRequest(c, token, seq) {
  const spec = c.build(seq);
  const headers = {};
  if (spec.body) headers['Content-Type'] = 'application/json';
  if (c.auth && token) headers.Authorization = 'Bearer ' + token;
  const t0 = performance.now();
  const res = await fetch(API + spec.url, {
    method: spec.method, headers, body: spec.body,
    signal: AbortSignal.timeout(TIMEOUT),
  });
  let json = null;
  try { json = await res.json(); } catch (_) { /* 非 JSON 响应 */ }
  const ms = Math.round((performance.now() - t0) * 10) / 10;
  if (res.status === 200 && json && json.code === 200) return { ok: true, ms };
  return {
    ok: false, ms,
    reason: res.status !== 200 ? `HTTP_${res.status}` : (json ? `CODE_${json.code}` : 'NON_JSON'),
  };
}

async function runStep(c, concurrency, durationMs, token, seqStart) {
  const deadline = Date.now() + durationMs;
  const latencies = [];
  const errors = {};
  let ok = 0, fail = 0, seq = seqStart;
  const cpuSamples = [];

  let sampling = false;
  const sampler = setInterval(() => {
    if (sampling) return;
    sampling = true;
    statsSnapshot().then((s) => {
      for (const [name, v] of Object.entries(s)) {
        if (!cpuSamples[name]) cpuSamples[name] = [];
        cpuSamples[name].push(v.cpu);
      }
    }).finally(() => { sampling = false; });
  }, 1000);

  async function worker() {
    while (Date.now() < deadline) {
      const mySeq = seq++;
      try {
        const r = await oneRequest(c, token, mySeq);
        if (r.ok) { ok++; latencies.push(r.ms); }
        else { fail++; errors[r.reason] = (errors[r.reason] || 0) + 1; }
      } catch (e) {
        fail++;
        const reason = String(e.name === 'TimeoutError' || e.message?.includes('timeout') ? 'TIMEOUT' : 'NETWORK');
        errors[reason] = (errors[reason] || 0) + 1;
      }
    }
  }

  await Promise.all(Array.from({ length: concurrency }, () => worker()));
  clearInterval(sampler);

  const seconds = durationMs / 1000;
  const total = ok + fail;
  const cpuPeak = {};
  for (const [name, arr] of Object.entries(cpuSamples)) {
    cpuPeak[name] = Math.round(Math.max(...arr) * 10) / 10;
  }
  return {
    concurrency,
    durationSec: seconds,
    total, ok, fail,
    qps: Math.round((ok / seconds) * 10) / 10,
    errorRate: total ? Math.round((fail / total) * 10000) / 100 : 0,
    p50Ms: percentile(latencies, 0.50),
    p95Ms: percentile(latencies, 0.95),
    p99Ms: percentile(latencies, 0.99),
    maxMs: latencies.length ? Math.round(Math.max(...latencies) * 10) / 10 : 0,
    errors,
    cpuPeak,
  };
}

(async () => {
  console.log(`[benchmark] suite=${SUITE} steps=${STEPS.join(',')} duration=${DURATION / 1000}s/档 timeout=${TIMEOUT}ms`);
  const token = await login();
  const startedAt = new Date().toISOString();
  const result = {
    startedAt, suite: SUITE, gateway: API,
    steps: STEPS, durationSec: DURATION / 1000,
    host: { cpuCores: require('os').cpus().length, node: process.version, platform: process.platform },
    before: await statsSnapshot(),
    cases: [],
  };

  for (const c of activeCases) {
    console.log(`\n--- ${c.name} (${c.id}) ---`);
    const entry = { id: c.id, name: c.name, group: c.group, rows: [] };
    let seq = 0;
    for (const concurrency of STEPS) {
      // /ai/chat 会写会话与 LLM 调用，限制最高并发，避免污染库与拖垮其它链路
      if (c.group === 'chat' && concurrency > 32) continue;
      const row = await runStep(c, concurrency, DURATION, token, seq);
      entry.rows.push(row);
      seq += row.total;
      console.log(`  并发=${String(concurrency).padStart(3)}  QPS=${String(row.qps).padStart(7)}  ` +
        `P50=${String(row.p50Ms).padStart(6)}ms P95=${String(row.p95Ms).padStart(6)}ms ` +
        `P99=${String(row.p99Ms).padStart(6)}ms  错误=${row.fail}/${row.total} (${row.errorRate}%) ` +
        `CPU峰值(gw/know/es/emb)=${row.cpuPeak['medical-qa-gateway'] || 0}%/` +
        `${row.cpuPeak['medical-qa-knowledge-service'] || 0}%/` +
        `${row.cpuPeak['medical-qa-es'] || 0}%/` +
        `${row.cpuPeak['medical-qa-embedding'] || 0}%`);
      await new Promise((r) => setTimeout(r, 500));
    }
    result.cases.push(entry);
  }
  result.finishedAt = new Date().toISOString();
  result.after = await statsSnapshot();

  const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  const jsonPath = path.join(REPORTS, `benchmark-${stamp}.json`);
  const mdPath = path.join(REPORTS, `benchmark-${stamp}.md`);
  const json = JSON.stringify(result, null, 2);
  fs.writeFileSync(jsonPath, json, 'utf8');
  fs.writeFileSync(path.join(REPORTS, 'benchmark-latest.json'), json, 'utf8');

  const lines = [
    `# 医疗问答系统阶梯式 QPS 压测报告`, '',
    `- 时间：${result.startedAt} ~ ${result.finishedAt}`,
    `- 模式：${SUITE}；每档 ${DURATION / 1000}s；超时 ${TIMEOUT}ms`,
    `- 环境：${result.host.cpuCores} 核 CPU，Node ${result.host.node}，网关 ${API}`, '',
  ];
  for (const c of result.cases) {
    lines.push(`## ${c.name}（${c.id}）`, '',
      '| 并发 | 成功/总数 | QPS | P50(ms) | P95(ms) | P99(ms) | Max(ms) | 错误率 | 错误明细 |',
      '|---:|---:|---:|---:|---:|---:|---:|---:|---|');
    for (const r of c.rows) {
      lines.push(`| ${r.concurrency} | ${r.ok}/${r.total} | ${r.qps} | ${r.p50Ms} | ${r.p95Ms} | ${r.p99Ms} | ${r.maxMs} | ${r.errorRate}% | ${Object.entries(r.errors).map(([k, v]) => `${k}:${v}`).join(', ') || '-'} |`);
    }
    lines.push('');
  }
  lines.push('## 容器 CPU 峰值（%）', '',
    '| 接口 | 并发 | gateway | knowledge | mini | es | embedding | postgres | redis |',
    '|---|---:|---:|---:|---:|---:|---:|---:|---:|');
  for (const c of result.cases) {
    for (const r of c.rows) {
      const p = r.cpuPeak;
      lines.push(`| ${c.id} | ${r.concurrency} | ${p['medical-qa-gateway'] || 0} | ${p['medical-qa-knowledge-service'] || 0} | ${p['medical-qa-mini-service'] || 0} | ${p['medical-qa-es'] || 0} | ${p['medical-qa-embedding'] || 0} | ${p['medical-qa-postgres'] || 0} | ${p['medical-qa-redis'] || 0} |`);
    }
  }
  const md = lines.join('\n') + '\n';
  fs.writeFileSync(mdPath, md, 'utf8');
  fs.writeFileSync(path.join(REPORTS, 'benchmark-latest.md'), md, 'utf8');
  console.log(`\n[benchmark] 报告已落盘：${jsonPath} / ${mdPath}`);
})().catch((e) => {
  console.error('[benchmark] 失败:', e);
  process.exit(1);
});
