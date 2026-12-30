#!/usr/bin/env node
/**
 * 幂等初始化搜索事件与平台操作日志的 ES 索引模板、读写别名与当月索引。
 *
 * 用法：
 *   node scripts/es/init-event-templates.js            # 初始化模板 + 别名 + 当月索引
 *   node scripts/es/init-event-templates.js --cleanup   # 额外删除 180 天前的按月索引
 *
 * 环境变量 ES_URL（默认 http://127.0.0.1:9200）、EVENT_RETENTION_DAYS（默认 180）。
 * 两套索引与 medical_chunk_v* 完全隔离，不加入 medical_chunk_read 公开读别名。
 */
'use strict';

const fs = require('fs');
const path = require('path');

const ES_URL = (process.env.ES_URL || 'http://127.0.0.1:9200').replace(/\/+$/, '');
const RETENTION_DAYS = Number(process.env.EVENT_RETENTION_DAYS || 180);
const CLEANUP = process.argv.includes('--cleanup');

const SPECS = [
  {
    templateFile: 'medical_search_events_template.json',
    name: 'medical_search_events_template',
    prefix: 'medical_search_event-',
    readAlias: 'medical_search_event_read',
    writeAlias: 'medical_search_event_write'
  },
  {
    templateFile: 'medical_audit_events_template.json',
    name: 'medical_audit_events_template',
    prefix: 'medical_audit_event-',
    readAlias: 'medical_audit_event_read',
    writeAlias: 'medical_audit_event_write'
  }
];

async function req(method, uri, body) {
  const res = await fetch(ES_URL + uri, {
    method,
    headers: body == null ? {} : { 'Content-Type': 'application/json;charset=UTF-8' },
    body: body == null ? undefined : JSON.stringify(body)
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = text; }
  if (!res.ok) throw new Error(`${method} ${uri} HTTP ${res.status}: ${text.slice(0, 400)}`);
  return json;
}

function monthSuffix(date = new Date()) {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  return `${y}.${m}`;
}

async function main() {
  for (const spec of SPECS) {
    const template = JSON.parse(fs.readFileSync(path.join(__dirname, spec.templateFile), 'utf8'));
    await req('PUT', `/_index_template/${spec.name}`, template);
    console.log(`[OK] 模板 ${spec.name} -> ${template.index_patterns.join(',')}`);

    const index = spec.prefix + monthSuffix();
    const exists = await req('HEAD', `/${index}`).then(() => true, () => false);
    if (!exists) {
      await req('PUT', `/${index}`, {
        aliases: {
          [spec.readAlias]: {},
          [spec.writeAlias]: { is_write_index: true }
        }
      });
      console.log(`[OK] 创建索引 ${index} 并绑定别名 ${spec.readAlias}/${spec.writeAlias}`);
    } else {
      await req('POST', '/_aliases', {
        actions: [
          { add: { index, alias: spec.readAlias } },
          { add: { index, alias: spec.writeAlias, is_write_index: true } }
        ]
      });
      console.log(`[OK] 索引 ${index} 已存在，补齐别名 ${spec.readAlias}/${spec.writeAlias}`);
    }
  }

  if (CLEANUP) {
    const cutoff = new Date();
    cutoff.setDate(cutoff.getDate() - RETENTION_DAYS);
    const cutoffPrefix = cutoff.getFullYear() + '.' + String(cutoff.getMonth() + 1).padStart(2, '0');
    for (const spec of SPECS) {
      const all = await req('GET', `/_cat/indices/${spec.prefix}*?format=json`);
      for (const row of all) {
        const suffix = row.index.slice(spec.prefix.length);
        // 只删 YYYY.MM 格式且早于保留截止月的索引；写别名当前指向的索引永不删除
        if (!/^\d{4}\.\d{2}$/.test(suffix) || suffix >= cutoffPrefix) continue;
        const aliases = await req('GET', `/${row.index}/_alias`).then(o => Object.keys(o[row.index]?.aliases || {}));
        if (aliases.includes(spec.writeAlias)) {
          console.log(`[SKIP] ${row.index} 仍为写别名指向索引`);
          continue;
        }
        await req('DELETE', `/${row.index}`);
        console.log(`[CLEANUP] 删除过期索引 ${row.index}（保留 ${RETENTION_DAYS} 天）`);
      }
    }
  }
}

main().catch(e => { console.error('[FAIL]', e.message); process.exit(1); });
