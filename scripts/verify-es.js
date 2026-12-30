// Elasticsearch + Kibana 全链路验收（容器健康 / IK+医疗词典 / 管道与模板 / 样例导入 / 关键词与 kNN 命中 / 真实库导入 / Kibana）
// 用法：node scripts\verify-es.js        （幂等：样例与真实库均为覆盖写，可重复执行）
const fs = require('fs');
const path = require('path');
const { execSync, execFileSync } = require('child_process');
const { Client } = require('pg');

const ROOT = path.resolve(__dirname, '..');
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'));
const DB = CFG.database;
const EMB_CFG = CFG.embedding || {};
const ES = `http://127.0.0.1:${CFG.ports.es || 9200}`;
const KB = `http://127.0.0.1:${CFG.ports.kibana || 5601}`;
const EMB_URL = `http://127.0.0.1:${CFG.ports.embedding || 8090}/v1/embeddings`;
const READ = 'medical_chunk_read';
const INDEX = 'medical_chunk_v1';
const SAMPLE_FILE = path.join(__dirname, 'es', 'sample-import.ndjson');
const IMPORT_JS = path.join(__dirname, 'es-import.js');

let pass = 0;
let fail = 0;
function check(name, ok, extra = '') {
  ok ? pass++ : fail++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`);
}

async function req(method, url, body) {
  const headers = {};
  let payload;
  if (body !== undefined) {
    headers['Content-Type'] = typeof body === 'string' ? 'application/x-ndjson' : 'application/json';
    payload = typeof body === 'string' ? body : JSON.stringify(body);
  }
  try {
    const res = await fetch(url, { method, headers, body: payload, signal: AbortSignal.timeout(30000) });
    const text = await res.text();
    let json = null;
    try { json = JSON.parse(text); } catch (_) { /* 非 JSON 响应 */ }
    return { status: res.status, text, json };
  } catch (e) {
    return { status: 0, text: String(e.message || e), json: null };
  }
}
const es = (method, p, body) => req(method, ES + p, body);
const kb = (method, p, body, headers = {}) => req(method, KB + p, body);

function runImport(args) {
  try {
    const out = execFileSync(process.execPath, [IMPORT_JS, ...args], { cwd: ROOT, encoding: 'utf8', timeout: 180000 });
    return { ok: true, out };
  } catch (e) {
    return { ok: false, out: String((e.stdout || '') + (e.stderr || e.message || e)) };
  }
}
function dockerInspect(fmt, name) {
  try {
    return execSync(`docker inspect -f "${fmt}" ${name}`, { encoding: 'utf8' }).trim();
  } catch (e) {
    return '';
  }
}
async function pgCountEligible() {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user, password: DB.password, database: DB.name });
  await c.connect();
  try {
    const r = await c.query(
      'SELECT count(*)::int AS cnt FROM v_rag_eligible_chunks v JOIN medical_chunk m ON m.id = v.chunk_id WHERE m.embedding IS NOT NULL'
    );
    return r.rows[0].cnt;
  } finally {
    await c.end();
  }
}
async function embed(text) {
  const headers = { 'Content-Type': 'application/json' };
  if (EMB_CFG.api_key) headers.Authorization = `Bearer ${EMB_CFG.api_key}`;
  const res = await fetch(EMB_URL, {
    method: 'POST',
    headers,
    body: JSON.stringify({ model: EMB_CFG.model || 'BAAI/bge-small-zh-v1.5', input: [text] }),
  });
  const json = await res.json();
  return json.data[0].embedding;
}

(async () => {
  // ---------- 1. 容器与版本 ----------
  check('容器 medical-qa-es 健康状态 healthy', dockerInspect('{{.State.Health.Status}}', 'medical-qa-es') === 'healthy',
    dockerInspect('{{.State.Health.Status}}', 'medical-qa-es') || 'inspect 失败');
  check('容器 medical-qa-kibana 健康状态 healthy', dockerInspect('{{.State.Health.Status}}', 'medical-qa-kibana') === 'healthy',
    dockerInspect('{{.State.Health.Status}}', 'medical-qa-kibana') || 'inspect 失败');
  const esInitExit = dockerInspect('{{.State.Status}}/{{.State.ExitCode}}', 'medical-qa-es-init');
  check('一次性任务 medical-qa-es-init 已成功执行（exited/0）', esInitExit === 'exited/0', esInitExit || '尚未运行');

  const root = await es('GET', '/');
  check('ES 版本为 8.17.0', root.status === 200 && root.json?.version?.number === '8.17.0', `HTTP ${root.status} ${root.json?.version?.number || ''}`);

  const health = await es('GET', '/_cluster/health');
  check('ES 单节点集群 green/yellow', health.status === 200 && ['green', 'yellow'].includes(health.json?.status) && health.json?.number_of_nodes === 1,
    `status=${health.json?.status} nodes=${health.json?.number_of_nodes}`);

  // ---------- 2. IK 分词与医疗词典 ----------
  const plugins = await es('GET', '/_cat/plugins?format=json');
  const ik = (plugins.json || []).find((p) => p.component === 'analysis-ik');
  check('IK 分词插件已安装（analysis-ik 8.17.0）', !!ik && ik.version === '8.17.0', ik ? `${ik.component} ${ik.version}` : '未找到');

  const anCn = await es('POST', '/_analyze', { analyzer: 'ik_max_word', text: '二甲双胍联合司美格鲁肽治疗2型糖尿病' });
  const cnTokens = (anCn.json?.tokens || []).map((t) => t.token);
  check('IK 中文分词：命中医疗词典词「司美格鲁肽」', cnTokens.includes('司美格鲁肽'), cnTokens.slice(0, 12).join(' / '));
  check('IK 中文分词：命中医疗词典词「2型糖尿病」', cnTokens.includes('2型糖尿病'), '');
  check('IK 中文分词：命中「二甲双胍」', cnTokens.includes('二甲双胍'), '');

  const anEn = await es('POST', '/_analyze', { analyzer: 'ik_max_word', text: 'Hypertension Lifestyle' });
  const enTokens = (anEn.json?.tokens || []).map((t) => t.token);
  check('IK 英文按小写词元切分（hypertension / lifestyle）', enTokens.includes('hypertension') && enTokens.includes('lifestyle'), enTokens.join(' / '));

  // ---------- 3. 管道 / 模板 / 索引 / 别名 ----------
  const pipe = await es('GET', '/_ingest/pipeline/medical_chunk_pipeline');
  check('ingest pipeline medical_chunk_pipeline 存在', pipe.status === 200 && (pipe.json?.medical_chunk_pipeline?.processors || []).length >= 5,
    `processors=${(pipe.json?.medical_chunk_pipeline?.processors || []).length}`);

  const tpl = await es('GET', '/_index_template/medical_chunks_template');
  const tplDef = (tpl.json?.index_templates || [])[0]?.index_template;
  check('索引模板 medical_chunks_template 存在且匹配 medical_chunk_v*', tpl.status === 200 && (tplDef?.index_patterns || []).includes('medical_chunk_v*'),
    JSON.stringify(tplDef?.index_patterns || []));

  const idxHead = await es('GET', `/${INDEX}`);
  check(`索引 ${INDEX} 已创建`, idxHead.status === 200, `HTTP ${idxHead.status}`);

  const aliasRead = await es('GET', `/_alias/${READ}`);
  check(`读别名 ${READ} 指向 ${INDEX}`, aliasRead.status === 200 && !!aliasRead.json?.[INDEX], Object.keys(aliasRead.json || {}).join(','));
  const aliasWrite = await es('GET', '/_alias/medical_chunk_write');
  check('写别名 medical_chunk_write 可写（is_write_index=true）', aliasWrite.status === 200 && aliasWrite.json?.[INDEX]?.aliases?.medical_chunk_write?.is_write_index === true,
    JSON.stringify(aliasWrite.json?.[INDEX]?.aliases?.medical_chunk_write || {}));

  const props = idxHead.json?.[INDEX]?.mappings?.properties || {};
  check('mapping：embedding dense_vector(512, cosine) + content ik_max_word + search_all',
    props.embedding?.type === 'dense_vector' && props.embedding?.dims === 512 && props.embedding?.similarity === 'cosine'
      && props.content?.analyzer === 'ik_max_word' && props.search_all?.type === 'text', '');

  // ---------- 4. 管道模拟（校验清洗规则与必填校验） ----------
  const sim = await es('POST', '/_ingest/pipeline/medical_chunk_pipeline/_simulate', {
    docs: [
      { _source: { chunk_id: 'sim-ok', chunk_title: '  高血压用药  ', content: '示例内容', status: ' published ', review_status: 'approved', expire_date: '2030-12-31' } },
      { _source: { chunk_id: 'sim-bad', chunk_title: '缺正文' } },
    ],
  });
  const simOk = sim.json?.docs?.[0]?.doc?._source || {};
  const simBad = sim.json?.docs?.[1] || {};
  check('管道清洗：去空白 + 状态大写 + 写入 indexed_at',
    simOk.chunk_title === '高血压用药' && simOk.status === 'PUBLISHED' && simOk.review_status === 'APPROVED'
      && !!simOk.indexed_at && String(simOk.expire_date || '').startsWith('2030-12-31'), JSON.stringify({ title: simOk.chunk_title, status: simOk.status, indexed_at: simOk.indexed_at }));
  check('管道校验：缺少 content 的文档被拒绝', !!simBad.error || !!sim.json?.docs?.[1]?.error, String(simBad.error?.reason || sim.json?.docs?.[1]?.error?.message || '').slice(0, 80));

  // ---------- 5. 样例导入 + 关键词命中 ----------
  const impSample = runImport(['--file', SAMPLE_FILE]);
  check('样例导入（2 条，带 512 维向量）成功', impSample.ok && /成功 2 \/ 失败 0/.test(impSample.out),
    (impSample.out.match(/文档导入完成.*/) || [impSample.out.slice(-120)])[0].trim());

  const kw = await es('POST', `/${READ}/_search`, {
    size: 3,
    _source: ['chunk_id', 'chunk_title', 'review_status', 'status'],
    query: {
      bool: {
        must: [{ match: { search_all: { query: '高血压 低盐饮食' } } }],
        filter: [{ term: { review_status: 'APPROVED' } }, { term: { status: 'PUBLISHED' } }],
      },
    },
  });
  const kwHits = kw.json?.hits?.hits || [];
  check('关键词检索命中样例「高血压患者的饮食管理」', kw.status === 200 && kwHits.length >= 1 && kwHits[0]._id === 'sample-hypertension-diet-001',
    kwHits.map((h) => h._id).join(','));

  // ---------- 6. 合规过滤校验 ----------
  const total = await es('POST', `/${READ}/_count`, { query: { match_all: {} } });
  const approved = await es('POST', `/${READ}/_count`, { query: { term: { review_status: 'APPROVED' } } });
  const published = await es('POST', `/${READ}/_count`, { query: { term: { status: 'PUBLISHED' } } });
  check('索引内仅含合规切片（review_status=APPROVED 且 status=PUBLISHED）',
    total.json?.count > 0 && total.json?.count === approved.json?.count && total.json?.count === published.json?.count,
    `total=${total.json?.count} approved=${approved.json?.count} published=${published.json?.count}`);

  // ---------- 7. 向量 kNN 命中 ----------
  const vector = await embed('高血压患者每天盐摄入量应该控制在多少');
  const knn = await es('POST', `/${READ}/_search`, {
    size: 3,
    _source: ['chunk_id', 'chunk_title', 'document_title'],
    knn: {
      field: 'embedding',
      query_vector: vector,
      k: 3,
      num_candidates: 50,
      filter: { bool: { must: [{ term: { review_status: 'APPROVED' } }, { term: { status: 'PUBLISHED' } }] } },
    },
  });
  const knnHits = knn.json?.hits?.hits || [];
  check('kNN 语义检索命中样例「高血压患者的饮食管理」（Top1，score>0.8）',
    knn.status === 200 && knnHits.length >= 1 && knnHits[0]._id === 'sample-hypertension-diet-001' && knnHits[0]._score > 0.8,
    knnHits.map((h) => `${h._id}:${h._score.toFixed(3)}`).join(','));

  // ---------- 8. 真实知识库导入 + 命中 ----------
  const dbCount = await pgCountEligible();
  const impDb = runImport(['--from-db']);
  check(`真实库导入（PostgreSQL 合规切片 ${dbCount} 条）成功`, impDb.ok && new RegExp(`成功 ${dbCount} / 失败 0`).test(impDb.out),
    (impDb.out.match(/文档导入完成.*/) || [impDb.out.slice(-120)])[0].trim());

  const realCount = await es('POST', `/${READ}/_count`, { query: { bool: { must_not: [{ prefix: { chunk_id: 'sample-' } }] } } });
  check('索引内真实切片数与 PostgreSQL 白名单视图一致', realCount.json?.count === dbCount, `ES=${realCount.json?.count} PG=${dbCount}`);

  const kwEn = await es('POST', `/${READ}/_search`, {
    size: 3,
    _source: ['chunk_id', 'document_title', 'chunk_title'],
    query: { match: { content: { query: 'hypertension blood pressure' } } },
  });
  const enHits = kwEn.json?.hits?.hits || [];
  check('真实切片英文关键词命中（hypertension blood pressure）', kwEn.status === 200 && enHits.length >= 1,
    `total=${kwEn.json?.hits?.total?.value} top=${enHits[0]?._source?.document_title || ''}`);

  const kwZh = await es('POST', `/${READ}/_search`, {
    size: 3,
    _source: ['chunk_id', 'document_title', 'chunk_title'],
    query: { match: { content: { query: '限盐' } } },
  });
  const zhHits = kwZh.json?.hits?.hits || [];
  check('真实切片中文关键词命中（限盐，ik_smart）', kwZh.status === 200 && zhHits.length >= 1,
    `total=${kwZh.json?.hits?.total?.value} top=${zhHits[0]?._source?.document_title || ''}`);

  const kwTitle = await es('POST', `/${READ}/_search`, {
    size: 3,
    _source: ['chunk_id', 'document_title'],
    query: { multi_match: { query: '高血压 生活方式干预', fields: ['chunk_title^3', 'document_title^2', 'content', 'section_path^2'] } },
  });
  check('真实切片多字段加权检索命中（高血压 生活方式干预）', kwTitle.status === 200 && (kwTitle.json?.hits?.total?.value || 0) >= 1,
    `total=${kwTitle.json?.hits?.total?.value}`);

  // ---------- 9. Kibana ----------
  const kbStatus = await kb('GET', '/api/status');
  check('Kibana 可用（overall level=available，版本与 ES 一致）',
    kbStatus.status === 200 && kbStatus.json?.status?.overall?.level === 'available' && kbStatus.json?.version?.number === root.json?.version?.number,
    `level=${kbStatus.json?.status?.overall?.level} version=${kbStatus.json?.version?.number}`);

  const views = await kb('GET', '/api/data_views');
  const dvRef = (views.json?.data_view || []).find((v) => v.title === READ);
  const dvDetail = dvRef ? await kb('GET', `/api/data_views/data_view/${dvRef.id}`) : { json: {} };
  const dv = dvDetail.json?.data_view;
  check(`Kibana data view ${READ} 已创建（无时间字段，Discover 默认展示全部文档）`, !!dv && !dv.timeFieldName,
    dv ? `id=${dv.id} timeFieldName=${JSON.stringify(dv.timeFieldName)}` : JSON.stringify(views.json || {}).slice(0, 120));

  const kbHome = await kb('GET', '/');
  check('Kibana 首页可访问（HTTP 200）', kbHome.status === 200 && /kibana/i.test(kbHome.text), `HTTP ${kbHome.status}`);

  // ---------- 10. 清理样例（样例仅用于本脚本验证，不留在真实召回索引里） ----------
  const cleanRes = await es('POST', '/medical_chunk_write/_delete_by_query?refresh=true', {
    query: { prefix: { chunk_id: 'sample-' } },
  });
  const sampleLeft = await es('POST', `/${READ}/_count`, { query: { prefix: { chunk_id: 'sample-' } } });
  check('样例数据已从索引清理（不进入真实召回）', cleanRes.status === 200 && sampleLeft.json?.count === 0,
    `deleted=${cleanRes.json?.deleted ?? '?'} remain=${sampleLeft.json?.count}`);

  const afterClean = await es('POST', `/${READ}/_count`, { query: { match_all: {} } });
  check('清理后索引只含真实库合规切片（计数与 PG 一致）', afterClean.json?.count === dbCount,
    `ES=${afterClean.json?.count} PG=${dbCount}`);

  console.log(`\n[verify-es] 汇总: PASS=${pass} FAIL=${fail}`);
  process.exit(fail ? 1 : 0);
})().catch((e) => {
  console.error('verify-es 执行异常:', e);
  process.exit(1);
});
