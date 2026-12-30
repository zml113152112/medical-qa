#!/usr/bin/env node
/**
 * 一次性迁移 PG sys_audit_log 历史记录到 ES 独立索引 medical_audit_event-*（只读 PG，不删不改原表）。
 * 使用固定 _id = pg-audit-<id>，重复执行幂等覆盖，不产生重复文档。
 *
 * 用法：node scripts/es/migrate-audit-to-es.js
 * 环境变量 ES_URL（默认 http://127.0.0.1:9200）。
 */
'use strict';

const { Client } = require('../node_modules/pg');
const CFG = require('../../config/deploy.json');

const ES_URL = (process.env.ES_URL || 'http://127.0.0.1:9200').replace(/\/+$/, '');
const WRITE_ALIAS = 'medical_audit_event_write';

function mask(text) {
  if (text == null) return null;
  return String(text)
    .replace(/(?<!\d)1[3-9]\d{9}(?!\d)/g, '1**********')
    .replace(/(?<!\d)\d{17}[\dXx](?!\d)/g, '******************')
    .replace(/[\w.+-]+@[\w-]+\.[\w.]+/g, '***@***.***');
}

function iso(date) {
  if (!date) return new Date().toISOString();
  if (date instanceof Date) return date.toISOString();
  return String(date).replace(' ', 'T') + 'Z';
}

async function bulk(lines) {
  const res = await fetch(ES_URL + '/_bulk', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-ndjson;charset=UTF-8' },
    body: lines.join('\n') + '\n'
  });
  const json = await res.json();
  if (!res.ok || json.errors) {
    throw new Error(`bulk failed HTTP ${res.status}: ${JSON.stringify(json).slice(0, 500)}`);
  }
  return json.items.length;
}

async function main() {
  const db = new Client(CFG.database);
  await db.connect();
  try {
    const { rows } = await db.query('SELECT id, operator, operation, target_type, target_id, detail, ip, create_time FROM sys_audit_log ORDER BY id');
    console.log(`[INFO] PG sys_audit_log 共 ${rows.length} 条`);
    let migrated = 0;
    const BATCH = 200;
    for (let i = 0; i < rows.length; i += BATCH) {
      const lines = [];
      for (const r of rows.slice(i, i + BATCH)) {
        lines.push(JSON.stringify({ index: { _index: WRITE_ALIAS, _id: 'pg-audit-' + r.id } }));
        lines.push(JSON.stringify({
          '@timestamp': iso(r.create_time),
          event_id: 'pg-audit-' + r.id,
          operator: r.operator,
          operation: r.operation,
          target_type: r.target_type,
          target_id: r.target_id == null ? null : String(r.target_id),
          detail_masked: mask(r.detail),
          service: 'legacy-pg-sys-audit-log',
          result: 'SUCCESS',
          ip: r.ip
        }));
      }
      migrated += await bulk(lines);
    }
    await fetch(ES_URL + '/' + WRITE_ALIAS + '/_refresh', { method: 'POST' });
    const count = await fetch(ES_URL + '/' + 'medical_audit_event_read' + '/_count')
      .then(r => r.json()).then(j => j.count);
    console.log(`[OK] 已迁移 ${migrated} 条到 ES；medical_audit_event_read 当前总量=${count}`);
  } finally {
    await db.end();
  }
}

main().catch(e => { console.error('[FAIL]', e.message); process.exit(1); });
