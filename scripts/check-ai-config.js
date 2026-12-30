#!/usr/bin/env node
/**
 * AI_API_KEY 配置链路自检（只读，绝不打印密钥明文）。
 *
 * 用法：cd /d/medical-qa && node scripts/check-ai-config.js
 *
 * 检查项：
 *   1. deploy/docker/.env 中 AI_* 参数与 AI_API_KEY 是否已填写
 *   2. deploy/docker/docker-compose.yml 的 mini-service 是否透传 AI_API_KEY
 *   3. Nacos medical-qa-mini-service.yaml 线上/本地是否一致、api-key 是否已填写
 *   4. 运行容器 medical-qa-mini-service 的 AI_API_KEY 是否已注入
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const NACOS = process.env.NACOS_SERVER_ADDR || '127.0.0.1:8848';
const DATA_ID = 'medical-qa-mini-service.yaml';
const GROUP = 'DEFAULT_GROUP';
const DOCKER = 'C:/Program Files/Docker/Docker/resources/bin/docker.exe';

function readEnvFile(file) {
  const map = {};
  for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)$/);
    if (m) map[m[1]] = m[2].trim();
  }
  return map;
}

function httpGet(urlPath) {
  return new Promise((resolve) => {
    const [host, port] = NACOS.split(':');
    http.get({ host, port: Number(port || 8848), path: urlPath }, (res) => {
      res.setEncoding('utf8');
      let body = '';
      res.on('data', (c) => (body += c));
      res.on('end', () => resolve({ status: res.statusCode, body }));
    }).on('error', (e) => resolve({ status: 0, body: String(e.message || e) }));
  });
}

function apiKeyState(value) {
  const v = String(value || '').trim();
  if (!v || v === '${AI_API_KEY:}' || v === '""' || v === "''") return 'EMPTY';
  return `CONFIGURED(len=${v.length}, prefix=${v.slice(0, 3)}***)`;
}

function main() {
  const envPath = path.join(ROOT, 'deploy/docker/.env');
  const composePath = path.join(ROOT, 'deploy/docker/docker-compose.yml');
  const nacosLocalPath = path.join(ROOT, 'nacos-config', DATA_ID);
  const env = readEnvFile(envPath);
  const compose = fs.readFileSync(composePath, 'utf8');
  const nacosLocal = fs.readFileSync(nacosLocalPath, 'utf8');

  // 按行定位 services 下的 mini-service 段（不能按字符串 split，image: medical-qa-mini-service:1.0.0 也含同名片段）
  const composeLines = compose.split(/\r?\n/);
  const start = composeLines.findIndex((l) => /^ {2}medical-qa-mini-service:\s*$/.test(l));
  let end = composeLines.length;
  for (let i = start + 1; i < composeLines.length; i++) {
    if (/^ {2}[a-z0-9-]+:\s*$/.test(composeLines[i])) { end = i; break; }
  }
  const miniBlock = start >= 0 ? composeLines.slice(start, end).join('\n') : '';
  const composePassesKey = /AI_API_KEY:\s*\$\{AI_API_KEY:-\}/.test(miniBlock);

  let containerKey = 'UNAVAILABLE';
  try {
    const out = execFileSync(DOCKER, ['exec', 'medical-qa-mini-service', 'env'], { encoding: 'utf8' });
    const line = out.split(/\r?\n/).find((l) => l.startsWith('AI_API_KEY='));
    containerKey = apiKeyState(line ? line.slice('AI_API_KEY='.length) : '');
  } catch (e) {
    containerKey = 'CONTAINER_NOT_RUNNING';
  }

  httpGet(`/nacos/v1/cs/configs?dataId=${encodeURIComponent(DATA_ID)}&group=${encodeURIComponent(GROUP)}`)
    .then((res) => {
      const remote = res.body;
      const keyLine = remote.split(/\r?\n/).find((l) => l.includes('api-key:')) || '';
      const nacosState = res.status === 200 ? apiKeyState(keyLine.replace(/^\s*api-key:\s*/, '')) : `ERROR(${res.status})`;

      console.log('=== AI_API_KEY 配置链路自检 ===');
      console.log(`provider       : ${env.AI_PROVIDER || '(unset)'}`);
      console.log(`base-url       : ${env.AI_BASE_URL || '(unset)'}`);
      console.log(`model          : ${env.AI_MODEL || '(unset)'}`);
      console.log(`.env AI_API_KEY: ${apiKeyState(env.AI_API_KEY)}`);
      console.log(`compose 透传   : ${composePassesKey ? 'YES' : 'NO'}`);
      console.log(`Nacos 线上一致 : ${remote === nacosLocal ? 'YES' : 'NO'}`);
      console.log(`Nacos api-key  : ${nacosState}`);
      console.log(`容器环境变量   : ${containerKey}`);

      const configured = apiKeyState(env.AI_API_KEY).startsWith('CONFIGURED')
        || (res.status === 200 && nacosState.startsWith('CONFIGURED'));
      if (!configured) {
        console.log('\n[结论] Key 未配置，等待确认；问答接口会返回可读的「API Key 未配置」提示，其余功能不受影响。');
      } else if (containerKey.startsWith('EMPTY') || containerKey.startsWith('CONFIGURED')) {
        const envConfigured = apiKeyState(env.AI_API_KEY).startsWith('CONFIGURED');
        const inlineConfigured = res.status === 200 && nacosState.startsWith('CONFIGURED');
        const matches = (envConfigured && containerKey.startsWith('CONFIGURED'))
          || (inlineConfigured && !envConfigured && containerKey.startsWith('CONFIGURED'));
        console.log(`\n[结论] Key 已配置；容器生效状态：${matches ? '已生效' : '未生效，需执行 docker compose -f deploy/docker/docker-compose.yml up -d --force-recreate medical-qa-mini-service'}`);
      }
    });
}

main();
