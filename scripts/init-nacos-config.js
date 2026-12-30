#!/usr/bin/env node
/**
 * 把 nacos-config/ 目录下的 *.yaml 发布到 Nacos 配置中心（幂等覆盖）。
 *
 * 用途：Docker 全栈中由一次性容器 naco-init 自动执行；也可在宿主机手动运行：
 *   cd /d D:\medical-qa && node scripts\init-nacos-config.js
 *
 * 环境变量：
 *   NACOS_SERVER_ADDR  默认 127.0.0.1:8848
 *   NACOS_CONFIG_DIR   默认 <脚本目录>/../nacos-config
 *   NACOS_GROUP        默认 DEFAULT_GROUP
 *   NACOS_NAMESPACE    默认空（public）
 *   NACOS_USERNAME / NACOS_PASSWORD  开启 Nacos 鉴权时提供
 *
 * 兼容 Nacos 3.x / 2.x：依次尝试 v3 admin -> v2 -> v1 发布端点，哪个成功用哪个。
 */
const http = require('http');
const fs = require('fs');
const path = require('path');

const SERVER = process.env.NACOS_SERVER_ADDR || '127.0.0.1:8848';
const CONFIG_DIR = process.env.NACOS_CONFIG_DIR || path.resolve(__dirname, '..', 'nacos-config');
const GROUP = process.env.NACOS_GROUP || 'DEFAULT_GROUP';
const NAMESPACE = process.env.NACOS_NAMESPACE || '';
const USERNAME = process.env.NACOS_USERNAME || '';
const PASSWORD = process.env.NACOS_PASSWORD || '';

function request(method, urlPath, form) {
  return new Promise((resolve) => {
    const body = form ? new URLSearchParams(form).toString() : null;
    const [host, port] = SERVER.split(':');
    const req = http.request(
      {
        host,
        port: Number(port || 8848),
        path: urlPath,
        method,
        headers: body
          ? { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8', 'Content-Length': Buffer.byteLength(body) }
          : {},
        timeout: 15000,
      },
      (res) => {
        let data = '';
        res.setEncoding('utf8');
        res.on('data', (c) => (data += c));
        res.on('end', () => resolve({ status: res.statusCode, body: data }));
      }
    );
    req.on('error', (e) => resolve({ status: 0, body: String(e.message || e) }));
    req.on('timeout', () => {
      req.destroy();
      resolve({ status: 0, body: 'timeout' });
    });
    if (body) req.write(body);
    req.end();
  });
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function waitReady(timeoutMs = 180000) {
  const deadline = Date.now() + timeoutMs;
  // Nacos 3.x 可用探测端点：服务端状态端点 /nacos/v3/admin/core/state 返回 200
  const probes = [
    '/nacos/v3/admin/core/state',
    '/nacos/v1/console/health/readiness',
    '/nacos/v2/console/health/readiness',
  ];
  let last = '';
  while (Date.now() < deadline) {
    for (const p of probes) {
      const res = await request('GET', p);
      last = `GET ${p} -> HTTP ${res.status} ${String(res.body).slice(0, 60)}`;
      if (res.status === 200) {
        return true;
      }
    }
    await sleep(2000);
  }
  console.error(`[nacos-init] Nacos 未在 ${timeoutMs / 1000}s 内就绪（${SERVER}）：${last}`);
  return false;
}

async function login() {
  if (!USERNAME || !PASSWORD) return '';
  for (const [p, form] of [
    ['/nacos/v3/auth/user/login', { username: USERNAME, password: PASSWORD }],
    ['/nacos/v1/auth/login', { username: USERNAME, password: PASSWORD }],
  ]) {
    const res = await request('POST', p, form);
    if (res.status === 200) {
      try {
        const json = JSON.parse(res.body);
        const token = json.accessToken || json.data?.accessToken || '';
        if (token) return token;
      } catch (_) {
        /* ignore */
      }
    }
  }
  console.warn('[nacos-init] 登录 Nacos 未取得 accessToken，继续以匿名方式尝试');
  return '';
}

function isOk(res) {
  if (res.status !== 200) return false;
  const body = String(res.body || '').trim();
  if (!body) return true;
  if (/^false$/i.test(body)) return false;
  try {
    const json = JSON.parse(body);
    if (typeof json.code === 'number' && json.code !== 0 && json.code !== 200) return false;
    if (json.data === false) return false;
    return true;
  } catch (_) {
    return !/error|exception|failed/i.test(body);
  }
}

async function publish(dataId, content, token) {
  const query = token ? `?accessToken=${encodeURIComponent(token)}` : '';
  // 当前 Nacos 3.0.3 standalone 关闭鉴权时：v3 admin 仍需管理员登录（403）、v2 已废弃（410），
  // v1 /nacos/v1/cs/configs 可用；开启鉴权后 v1 也可带 accessToken 调用。因此优先 v1，再回退 v3/v2。
  const candidates = [
    {
      name: 'v1',
      path: `/nacos/v1/cs/configs${query}`,
      form: { dataId, group: GROUP, tenant: NAMESPACE, content, type: 'yaml' },
    },
    {
      name: 'v3-admin',
      path: `/nacos/v3/admin/cs/config${query}`,
      form: { dataId, groupName: GROUP, namespaceId: NAMESPACE || 'public', content, type: 'yaml' },
    },
    {
      name: 'v2',
      path: `/nacos/v2/cs/config${query}`,
      form: { dataId, group: GROUP, namespaceId: NAMESPACE, content, type: 'yaml' },
    },
  ];
  for (const c of candidates) {
    const res = await request('POST', c.path, c.form);
    if (isOk(res)) {
      return { endpoint: c.name, ok: true, detail: `HTTP ${res.status} ${String(res.body).slice(0, 80)}` };
    }
  }
  return { endpoint: 'all', ok: false, detail: 'v3/v2/v1 全部失败' };
}

async function fetchConfig(dataId, token) {
  // 回读使用 Nacos 3 客户端读取接口（v1 的 GET 在 Nacos 3.0 已 410 下线）
  const query = token ? `&accessToken=${encodeURIComponent(token)}` : '';
  const candidates = [
    `/nacos/v3/client/cs/config?dataId=${encodeURIComponent(dataId)}&groupName=${encodeURIComponent(GROUP)}&namespaceId=${encodeURIComponent(NAMESPACE || 'public')}${query}`,
    `/nacos/v1/cs/configs?dataId=${encodeURIComponent(dataId)}&group=${encodeURIComponent(GROUP)}&tenant=${encodeURIComponent(NAMESPACE)}${query}`,
  ];
  for (const p of candidates) {
    const res = await request('GET', p);
    if (res.status !== 200 || !res.body) continue;
    try {
      const json = JSON.parse(res.body);
      if (json && json.data && typeof json.data.content === 'string') return json.data.content;
      if (typeof json === 'string') return json;
    } catch (_) {
      return res.body;
    }
  }
  return '';
}

/** 若用户已在 Nacos 控制台直接填写 DeepSeek API Key，重新发布配置时保留该密钥，避免被占位符覆盖。 */
async function preserveInlineApiKey(dataId, content, token) {
  if (dataId !== 'medical-qa-mini-service.yaml') return content;
  const online = await fetchConfig(dataId, token);
  const match = online.match(/^(\s*api-key:\s*)(.+)$/m);
  if (!match) return content;
  const val = match[2].trim();
  if (!val || val === '${AI_API_KEY:}' || val === '""' || val === "''") return content;
  return content.replace(/^(\s*api-key:\s*).+$/m, `$1${val}`);
}

(async () => {
  console.log(`[nacos-init] 目标 Nacos: ${SERVER}  配置目录: ${CONFIG_DIR}  group=${GROUP}`);
  if (!(await waitReady())) process.exit(1);

  if (!fs.existsSync(CONFIG_DIR)) {
    console.error(`[nacos-init] 配置目录不存在: ${CONFIG_DIR}`);
    process.exit(1);
  }
  const files = fs.readdirSync(CONFIG_DIR).filter((f) => /\.(ya?ml)$/i.test(f)).sort();
  if (files.length === 0) {
    console.error(`[nacos-init] ${CONFIG_DIR} 下没有 yaml 配置文件`);
    process.exit(1);
  }
  const token = await login();
  let failed = 0;
  for (const file of files) {
    let content = fs.readFileSync(path.join(CONFIG_DIR, file), 'utf8');
    content = await preserveInlineApiKey(file, content, token);
    const res = await publish(file, content, token);
    if (!res.ok) {
      console.error(`[FAIL] ${file} 发布失败: ${res.detail}`);
      failed += 1;
      continue;
    }
    const norm = (s) => String(s || '').replace(/\r\n/g, '\n').trim();
    // Nacos 3.0.3 配置写入后客户端回读存在短暂延迟（缓存/持久化异步），最多重试 12 次 × 1s
    let back = await fetchConfig(file, token);
    let ok = norm(back) === norm(content);
    for (let attempt = 1; !ok && attempt <= 12; attempt++) {
      await new Promise((r) => setTimeout(r, 1000));
      back = await fetchConfig(file, token);
      ok = norm(back) === norm(content);
    }
    console.log(`[PASS] ${file} -> ${res.endpoint} (${content.length} 字符, 回读 ${back.length} 字符) ${ok ? '校验一致' : '校验失败:内容不一致'}`);
    if (!ok) failed += 1;
  }
  console.log(`[nacos-init] 完成: ${files.length - failed}/${files.length} 个配置已发布到 Nacos`);
  process.exit(failed === 0 ? 0 : 1);
})();
