#!/usr/bin/env node
/**
 * Elasticsearch 初始化（幂等）：ingest pipeline + 索引模板 + 索引(读写别名) + Kibana data view。
 *
 * 用途：Docker 全栈中由一次性容器 es-init 自动执行；也可在宿主机手动运行：
 *   cd /d D:\medical-qa && node scripts\init-es.js   （本文件名为 es-init.js）
 *
 * 环境变量：
 *   ES_URL            默认 http://127.0.0.1:9200（容器内 http://elasticsearch:9200）
 *   KIBANA_URL        默认 http://127.0.0.1:5601（容器内 http://kibana:5601）
 *   ES_CONFIG_DIR     默认 <脚本目录>/es（含 medical_chunk_pipeline.json / medical_chunks_template.json）
 *   ES_SKIP_KIBANA=1  跳过 Kibana 检查（只初始化 ES 时用）
 *
 * 产物：
 *   - ingest pipeline : medical_chunk_pipeline（清洗 / 状态大写 / 日期标准化 / indexed_at）
 *   - index template  : medical_chunks_template（匹配 medical_chunk_v*，IK 分词 + 512 维 dense_vector）
 *   - index / alias   : medical_chunk_v1，读别名 medical_chunk_read、写别名 medical_chunk_write
 *   - Kibana data view: medical_chunk_read（时间字段 indexed_at）
 */
const fs = require('fs');
const path = require('path');

const ES = (process.env.ES_URL || 'http://127.0.0.1:9200').replace(/\/+$/, '');
const KIBANA = (process.env.KIBANA_URL || 'http://127.0.0.1:5601').replace(/\/+$/, '');
const CONFIG_DIR = process.env.ES_CONFIG_DIR || path.join(__dirname, 'es');
const SKIP_KIBANA = process.env.ES_SKIP_KIBANA === '1';

const INDEX = process.env.ES_INDEX || 'medical_chunk_v1';
const READ_ALIAS = process.env.ES_READ_ALIAS || 'medical_chunk_read';
const WRITE_ALIAS = process.env.ES_WRITE_ALIAS || 'medical_chunk_write';
const PIPELINE = process.env.ES_PIPELINE || 'medical_chunk_pipeline';
const TEMPLATE = process.env.ES_TEMPLATE || 'medical_chunks_template';
const DATA_VIEW = process.env.ES_DATA_VIEW || 'medical_chunk_read';

let pass = 0;
let fail = 0;
function check(name, ok, extra = '') {
  ok ? pass++ : fail++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`);
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function req(method, url, body, headers = {}) {
  const h = { ...headers };
  let payload;
  if (body !== undefined) {
    if (typeof body === 'string') {
      payload = body;
    } else {
      payload = JSON.stringify(body);
      h['Content-Type'] = 'application/json';
    }
  }
  try {
    const res = await fetch(url, { method, headers: h, body: payload, signal: AbortSignal.timeout(20000) });
    const text = await res.text();
    let json = null;
    try { json = JSON.parse(text); } catch (_) { /* 非 JSON 响应保留原文 */ }
    return { status: res.status, text, json };
  } catch (e) {
    return { status: 0, text: String(e.message || e), json: null };
  }
}

async function waitEs(timeoutMs = 180000) {
  const deadline = Date.now() + timeoutMs;
  let last = '';
  while (Date.now() < deadline) {
    const r = await req('GET', `${ES}/_cluster/health`);
    last = `HTTP ${r.status} ${String(r.text || '').slice(0, 120)}`;
    if (r.status === 200 && ['green', 'yellow'].includes(r.json?.status)) {
      return { ok: true, info: `status=${r.json.status}` };
    }
    await sleep(2000);
  }
  return { ok: false, info: last };
}

async function waitKibana(timeoutMs = 300000) {
  const deadline = Date.now() + timeoutMs;
  let last = '';
  while (Date.now() < deadline) {
    const r = await req('GET', `${KIBANA}/api/status`);
    last = `HTTP ${r.status} ${String(r.text || '').slice(0, 120)}`;
    if (r.status === 200 && r.json?.status?.overall?.level === 'available') {
      return { ok: true, info: `level=${r.json.status.overall.level}` };
    }
    await sleep(3000);
  }
  return { ok: false, info: last };
}

async function ensureDataView() {
  const list = await req('GET', `${KIBANA}/api/data_views`);
  const views = list.json?.data_view || [];
  const existing = views.find((v) => v.title === DATA_VIEW);
  if (existing) {
    // 知识切片是存量医学科普，不应按写入时间过滤；若历史视图仍带时间字段（indexed_at）则自动修正为无时间字段
    const detail = await req('GET', `${KIBANA}/api/data_views/data_view/${existing.id}`);
    const timeField = detail.json?.data_view?.timeFieldName;
    if (timeField) {
      const fix = await req(
        'POST',
        `${KIBANA}/api/data_views/data_view/${existing.id}`,
        { data_view: { title: DATA_VIEW, name: '医疗知识切片（ES 检索视图）', timeFieldName: '' } },
        { 'kbn-xsrf': 'medical-qa-es-init' }
      );
      check(`Kibana data view ${DATA_VIEW}`, fix.status === 200, `已存在（时间字段 ${timeField} → 无时间字段）HTTP ${fix.status}`);
      return;
    }
    check(`Kibana data view ${DATA_VIEW}`, true, '已存在（无时间字段，Discover 默认显示全部文档）');
    return;
  }
  const r = await req(
    'POST',
    `${KIBANA}/api/data_views/data_view`,
    { data_view: { title: DATA_VIEW, name: '医疗知识切片（ES 检索视图）', timeFieldName: '' } },
    { 'kbn-xsrf': 'medical-qa-es-init' }
  );
  check(`Kibana data view ${DATA_VIEW}`, r.status === 200 || r.status === 201, `HTTP ${r.status} ${String(r.text).slice(0, 160)}`);
}

(async () => {
  console.log(`[es-init] ES=${ES} KIBANA=${KIBANA} CONFIG_DIR=${CONFIG_DIR}`);

  const esReady = await waitEs();
  check('ES 就绪（cluster health green/yellow）', esReady.ok, esReady.info);
  if (!esReady.ok) finish();

  // 1) ingest pipeline
  const pipeline = JSON.parse(fs.readFileSync(path.join(CONFIG_DIR, 'medical_chunk_pipeline.json'), 'utf8'));
  let r = await req('PUT', `${ES}/_ingest/pipeline/${PIPELINE}`, pipeline);
  check(`ingest pipeline ${PIPELINE}`, r.status === 200 && r.json?.acknowledged === true, `HTTP ${r.status} ${String(r.text).slice(0, 120)}`);

  // 2) composable index template
  const template = JSON.parse(fs.readFileSync(path.join(CONFIG_DIR, 'medical_chunks_template.json'), 'utf8'));
  r = await req('PUT', `${ES}/_index_template/${TEMPLATE}`, template);
  check(`index template ${TEMPLATE}`, r.status === 200 && r.json?.acknowledged === true, `HTTP ${r.status} ${String(r.text).slice(0, 120)}`);

  // 3) 索引 + 读写别名（保留已有数据）
  const head = await req('HEAD', `${ES}/${INDEX}`);
  if (head.status === 404) {
    r = await req('PUT', `${ES}/${INDEX}`, {
      settings: { number_of_shards: 1, number_of_replicas: 0 },
      aliases: { [READ_ALIAS]: {}, [WRITE_ALIAS]: { is_write_index: true } },
    });
    check(`创建索引 ${INDEX}（含读写别名）`, r.status === 200 && r.json?.acknowledged === true, `HTTP ${r.status} ${String(r.text).slice(0, 120)}`);
  } else {
    const al = await req('GET', `${ES}/_alias/${INDEX}`);
    const cur = al.json?.[INDEX]?.aliases || {};
    const actions = [];
    if (!cur[READ_ALIAS]) actions.push({ add: { index: INDEX, alias: READ_ALIAS } });
    if (!cur[WRITE_ALIAS]) actions.push({ add: { index: INDEX, alias: WRITE_ALIAS, is_write_index: true } });
    if (actions.length) {
      r = await req('POST', `${ES}/_aliases`, { actions });
      check('补齐读写别名', r.status === 200 && r.json?.acknowledged === true, `HTTP ${r.status}`);
    } else {
      check(`索引已存在，保留原数据（${INDEX}）`, true);
    }
  }

  // 3.5) 已存在索引的 mapping 增量补齐（模板新增字段不会自动回填到已有索引）
  const extraProps = {
    content_hash: { type: 'keyword', ignore_above: 128 },
    source_page: { type: 'keyword', index: false, ignore_above: 256 },
  };
  const curMap = await req('GET', `${ES}/${INDEX}/_mapping`);
  const curProps = curMap.json?.[INDEX]?.mappings?.properties || {};
  const missingProps = {};
  for (const [k, v] of Object.entries(extraProps)) {
    if (!curProps[k]) missingProps[k] = v;
  }
  if (Object.keys(missingProps).length) {
    r = await req('PUT', `${ES}/${INDEX}/_mapping`, { properties: missingProps });
    check(`补齐已有索引 mapping 字段（${Object.keys(missingProps).join(', ')}）`,
      r.status === 200 && r.json?.acknowledged === true, `HTTP ${r.status} ${String(r.text).slice(0, 120)}`);
  }

  // 4) 模板生效校验
  const map = await req('GET', `${ES}/${INDEX}/_mapping`);
  const props = map.json?.[INDEX]?.mappings?.properties || {};
  check(
    '模板生效: embedding=dense_vector(512, cosine)',
    props.embedding?.type === 'dense_vector' && props.embedding?.dims === 512 && props.embedding?.similarity === 'cosine'
  );
  check('模板生效: content 使用 ik_max_word 分词', props.content?.analyzer === 'ik_max_word', String(props.content?.analyzer || 'missing'));
  check('模板生效: content_hash 用于索引补偿比对', props.content_hash?.type === 'keyword', String(props.content_hash?.type || 'missing'));

  // 5) Kibana data view
  if (!SKIP_KIBANA) {
    const kb = await waitKibana();
    check('Kibana 就绪（/api/status available）', kb.ok, kb.info);
    if (kb.ok) await ensureDataView();
  } else {
    console.log('SKIP  Kibana 初始化（ES_SKIP_KIBANA=1）');
  }

  finish();
})();

function finish() {
  console.log(`\n[es-init] 汇总: PASS=${pass} FAIL=${fail}`);
  process.exit(fail ? 1 : 0);
}
