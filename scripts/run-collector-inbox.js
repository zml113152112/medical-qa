/**
 * 管理员经网关触发投稿箱采集：POST /api/v1/knowledge/collector/run {"source":"inbox","autoPublish":true}
 * 用法：node scripts/run-collector-inbox.js [--no-publish]
 */
const http = require('http');
const CFG = require('../config/deploy.json');
const GW = CFG.ports.gateway;
const A = CFG.admin || {};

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
      x.on('end', () => { try { resolve(JSON.parse(d)); } catch (e) { reject(new Error('bad json: ' + d.slice(0, 200))); } });
    });
    r.on('error', reject);
    if (data) r.write(data);
    r.end();
  });
}

(async () => {
  const autoPublish = !process.argv.includes('--no-publish');
  const login = await gw('POST', '/auth/login', { username: A.username, password: A.password }, null);
  const token = login && login.data && login.data.token;
  if (!token) throw new Error('登录失败: ' + JSON.stringify(login).slice(0, 200));
  const t0 = Date.now();
  const res = await gw('POST', '/knowledge/collector/run', { source: 'inbox', autoPublish }, token);
  const ms = Date.now() - t0;
  console.log(`HTTP 耗时 ${ms}ms`);
  if (res.code !== 200) { console.log('失败:', JSON.stringify(res).slice(0, 500)); process.exit(1); }
  const d = res.data || {};
  console.log(`result=${d.result} fetched=${d.fetched} inserted=${d.inserted} skipped=${d.skipped} failed=${d.failed} chunks=${d.chunks} published=${d.published} vectorized=${d.vectorized} deferred=${d.vectorizeDeferred} durationMs=${d.durationMs}`);
  (d.sources || []).forEach((s) => console.log('  source:', JSON.stringify(s)));
  if (d.failures && d.failures.length) console.log('failures:', JSON.stringify(d.failures, null, 2));
})().catch((e) => { console.error('FAIL:', e.message); process.exit(1); });
