// 医疗数据采集后台服务专项验收（内置语料采集 / 入库切片 / 自动发布 / 向量化 / ES 可搜 / 投稿箱幂等 / 权限）
// 用法（在 D:\medical-qa 下）：node scripts\verify-collector.js
// 前提：knowledge 容器为最新镜像（含 /knowledge/collector 接口）、RAG_RETRIEVER=es、ES/Kibana 已启动。
const fs = require('fs')
const path = require('path')
const { execSync } = require('child_process')
const { Client } = require('pg')

const ROOT = path.resolve(__dirname, '..')
const CFG = JSON.parse(fs.readFileSync(path.join(ROOT, 'config', 'deploy.json'), 'utf8'))
const DB = CFG.database
const ADMIN = CFG.admin
const API = `http://127.0.0.1:${CFG.ports.gateway || 8088}/api/v1`
const ES = `http://127.0.0.1:${CFG.ports.es || 9200}`
const INBOX = path.join(ROOT, 'data', 'collector', 'inbox')
const READ = 'medical_chunk_read'

let pass = 0
let fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function req(p, { method = 'GET', token, body } = {}) {
  const headers = { ...(token ? { Authorization: 'Bearer ' + token } : {}) }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  try {
    const res = await fetch(API + p, {
      method, headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(120000),
    })
    return await res.json()
  } catch (e) {
    return { code: -1, message: String(e.message || e) }
  }
}

async function sql(text, params = []) {
  const c = new Client({ host: DB.host, port: DB.port, user: DB.user, password: DB.password, database: DB.name })
  await c.connect()
  try { return (await c.query(text, params)).rows } finally { await c.end() }
}

async function esCount() {
  try {
    const r = await fetch(`${ES}/${READ}/_count`, { signal: AbortSignal.timeout(10000) })
    return (await r.json()).count
  } catch (e) {
    return -1
  }
}

async function pgEligible() {
  const rows = await sql('SELECT count(*)::int AS cnt FROM v_rag_eligible_chunks')
  return rows[0].cnt
}

async function waitFor(fn, timeoutMs = 15000, intervalMs = 500) {
  const deadline = Date.now() + timeoutMs
  let last
  while (Date.now() < deadline) {
    last = await fn()
    if (last) return last
    await sleep(intervalMs)
  }
  return last
}

function dockerInspect(fmt, name) {
  try { return execSync(`docker inspect -f "${fmt}" ${name}`, { encoding: 'utf8' }).trim() } catch (e) { return '' }
}

;(async () => {
  // ---------- 1. 前置 ----------
  check('容器 medical-qa-knowledge-service / medical-qa-es 均 healthy',
    dockerInspect('{{.State.Health.Status}}', 'medical-qa-knowledge-service') === 'healthy'
    && dockerInspect('{{.State.Health.Status}}', 'medical-qa-es') === 'healthy')

  const login = await req('/auth/login', { method: 'POST', body: { username: ADMIN.username, password: ADMIN.password } })
  const token = login?.data?.token || ''
  check('管理员经网关登录成功', login?.code === 200 && token.length >= 16, `code=${login?.code}`)

  // ---------- 2. 权限与配置状态 ----------
  const anonStatus = await req('/knowledge/collector/status')
  const anonRun = await req('/knowledge/collector/run', { method: 'POST', body: {} })
  check('匿名访问采集状态/触发采集被网关拦截（401）', anonStatus?.code === 401 && anonRun?.code === 401,
    `status=${anonStatus?.code} run=${anonRun?.code}`)

  const st0 = await req('/knowledge/collector/status', { token })
  const srcNames = (st0.data?.sources || []).map((s) => `${s.name}:${s.type}:${s.enabled ? 'on' : 'off'}`)
  check('collector/status：enabled=true、scheduledAutoPublish=true、cron 与数据源配置正确',
    st0?.code === 200 && st0.data?.enabled === true && st0.data?.scheduledAutoPublish === true
    && typeof st0.data?.autoPublish === 'boolean'
    && !!st0.data?.cron && st0.data?.triggerVectorization === true
    && (st0.data?.sources || []).some((s) => s.name === 'builtin-medical-catalog' && s.type === 'catalog' && s.enabled)
    && (st0.data?.sources || []).some((s) => s.name === 'inbox' && s.type === 'inbox' && s.enabled)
    && (st0.data?.sources || []).some((s) => s.name === 'external-json' && s.type === 'http' && !s.enabled),
    `autoPublish=${st0.data?.autoPublish} scheduledAutoPublish=${st0.data?.scheduledAutoPublish} cron="${st0.data?.cron}" sources=${srcNames.join(',')}`)

  // ---------- 3. 手动触发采集（内置语料，幂等） ----------
  const t0 = Date.now()
  const run1 = await req('/knowledge/collector/run', { method: 'POST', token, body: { autoPublish: true } })
  const r1 = run1?.data || {}
  check('采集执行成功（ALL 源，result=OK，failed=0，拉取≥22 条）',
    run1?.code === 200 && r1.result === 'OK' && r1.failed === 0 && r1.fetched >= 22
    && (r1.inserted + r1.skipped) >= 22 && (r1.inserted === 0 || r1.chunks > 0) && r1.published >= 0,
    `inserted=${r1.inserted} skipped=${r1.skipped} fetched=${r1.fetched} chunks=${r1.chunks} published=${r1.published} ${Date.now() - t0}ms`)
  check('采集结果包含内置语料源与投稿箱源汇总',
    (r1.sources || []).some((s) => s.source === 'builtin-medical-catalog' && s.fetched >= 22 && s.failed === 0)
    && (r1.sources || []).some((s) => s.source === 'inbox'),
    (r1.sources || []).map((s) => `${s.source}:fetch=${s.fetched},ins=${s.inserted},skip=${s.skipped}`).join(' | '))

  const run2 = await req('/knowledge/collector/run', { method: 'POST', token, body: { autoPublish: true } })
  const r2 = run2?.data || {}
  check('重复采集幂等（第二次 inserted=0、skipped≥22、result=OK）',
    run2?.code === 200 && r2.inserted === 0 && r2.skipped >= 22 && r2.result === 'OK',
    `inserted=${r2.inserted} skipped=${r2.skipped}`)

  // ---------- 4. 入库质量（文档/切片/审核/标签/审计） ----------
  const docs = await sql(
    "SELECT id::text, title, review_status, status, parse_status, chunk_count, category_id, created_by, publish_by " +
    "FROM medical_document WHERE created_by='collector' ORDER BY id")
  check('内置语料已入库为 22 篇已审核已发布文档（parse=PARSED、有分类、chunk_count>0）',
    docs.length >= 22
    && docs.every((d) => d.review_status === 'APPROVED' && d.status === 'PUBLISHED' && d.parse_status === 'PARSED'
      && d.chunk_count > 0 && d.category_id != null && d.publish_by === 'collector'),
    `docs=${docs.length}`)

  const chunkAgg = await sql(
    "SELECT count(*)::int AS chunks, count(DISTINCT mc.document_id)::int AS docs_with_chunks " +
    "FROM medical_chunk mc JOIN medical_document d ON d.id=mc.document_id WHERE d.created_by='collector'")
  const chunkCountSum = docs.reduce((s, d) => s + d.chunk_count, 0)
  check('切片数与文档 chunk_count 一致，且每个切片均带 content_hash 与章节上下文元数据',
    chunkAgg[0].docs_with_chunks === docs.length && chunkAgg[0].chunks === chunkCountSum,
    `chunks=${chunkAgg[0].chunks} sum(chunk_count)=${chunkCountSum}`)
  const metaOk = await sql(
    "SELECT count(*)::int AS bad FROM medical_chunk mc JOIN medical_document d ON d.id=mc.document_id " +
    "WHERE d.created_by='collector' AND (mc.content_hash IS NULL OR mc.section_path IS NULL OR mc.context_meta IS NULL)")
  check('采集切片 content_hash / section_path / context_meta 均完整', metaOk[0].bad === 0, `bad=${metaOk[0].bad}`)

  const reviewRows = await sql(
    "SELECT count(*)::int AS cnt FROM medical_document_review WHERE reviewer='collector' AND action='APPROVE' AND result='APPROVED'")
  check('自动发布均写审核记录（APPROVE/APPROVED/reviewer=collector）', reviewRows[0].cnt >= docs.length, `reviews=${reviewRows[0].cnt}`)

  const tagRows = await sql(
    "SELECT count(*)::int AS cnt FROM medical_document_tag dt JOIN medical_document d ON d.id=dt.document_id WHERE d.created_by='collector'")
  check('采集文档标签已自动创建并绑定', tagRows[0].cnt >= docs.length, `relations=${tagRows[0].cnt}`)

  const auditRows = await sql(
    "SELECT (SELECT count(*)::int FROM sys_audit_log WHERE operation='COLLECTOR_INGEST') AS ingest, " +
    "(SELECT count(*)::int FROM sys_audit_log WHERE operation='COLLECTOR_RUN') AS runs")
  check('审计日志完整（COLLECTOR_INGEST 每条一次 + COLLECTOR_RUN 每次运行一次）',
    auditRows[0].ingest >= docs.length && auditRows[0].runs >= 2,
    `ingest=${auditRows[0].ingest} runs=${auditRows[0].runs}`)

  const embRows = await sql(
    "SELECT count(*)::int AS with_emb, count(*) FILTER (WHERE mc.embedding_status='INDEXED')::int AS indexed " +
    "FROM v_rag_eligible_chunks c JOIN medical_chunk mc ON mc.id=c.chunk_id JOIN medical_document d ON d.id=c.document_id " +
    "WHERE d.created_by='collector'")
  check('采集切片已完成向量化（512 维 INDEXED，可进入 ES 向量召回）',
    embRows[0].with_emb === chunkAgg[0].chunks && embRows[0].indexed === chunkAgg[0].chunks,
    `with_embedding=${embRows[0].with_emb} indexed=${embRows[0].indexed} total=${chunkAgg[0].chunks}`)

  // ---------- 5. ES 同步与检索命中 ----------
  const synced = await waitFor(async () => {
    const [es, pg] = [await esCount(), await pgEligible()]
    return es === pg && es > 0 ? { es, pg } : null
  }, 20000, 1000)
  check('ES 索引条数与 PG 合规切片一致（采集切片已自动同步）',
    !!synced, synced ? `ES=${synced.es} PG=${synced.pg}` : `ES=${await esCount()} PG=${await pgEligible()}`)

  const queries = [
    { q: '痛风患者血尿酸要控制在多少', expect: '痛风' },
    { q: '二甲双胍肾功能不全还能吃吗', expect: '二甲双胍' },
    { q: '中风120怎么快速识别脑卒中', expect: '脑卒中' },
  ]
  for (const item of queries) {
    const r = await req(`/knowledge/rag/search?question=${encodeURIComponent(item.q)}&topK=3`, { token })
    const hits = Array.isArray(r?.data) ? r.data : []
    const top = hits[0] || {}
    check(`检索命中采集知识：「${item.q}」Top1 含「${item.expect}」且 retriever=es`,
      r?.code === 200 && hits.length >= 1 && String(top.documentTitle || '').includes(item.expect) && top.retriever === 'es',
      `top=${top.documentTitle}:${top.score}`)
  }

  const chat = await req('/ai/chat', { method: 'POST', body: { question: '痛风患者血尿酸要控制在多少？' } })
  const refs = chat?.data?.references || []
  check('端到端 /ai/chat 引用到采集文档（references 含痛风科普条目）',
    chat?.code === 200 && refs.length >= 1 && refs.some((x) => String(x.source || x.title || '').includes('痛风')),
    `refs=${refs.length} top=${refs[0]?.source || refs[0]?.title || ''}`)

  // ---------- 6. 投稿箱采集（新增 → 幂等 → 可搜 → 清理） ----------
  const ts = Date.now()
  const title = `采集链路验证条目${ts}`
  const fileName = `verify-collector-${ts}.txt`
  const filePath = path.join(INBOX, fileName)
  const marker = `痛风急性发作期间应避免饮酒并限制高嘌呤食物${ts}`
  fs.writeFileSync(filePath, [
    `标题：${title}`,
    '来源机构：采集链路验证',
    '分类编码：ARTICLE',
    '标签：采集验证, 痛风',
    '发布日期：2026-12-01',
    `原文链接：collector://verify/${ts}`,
    '',
    '一、验证问题',
    `${marker}，具体用药请遵医嘱。`,
    '二、验证补充',
    '出现关节红肿热痛应及时就医，不要自行长期服用止痛药，以免掩盖病情。',
    '',
  ].join('\n'), 'utf8')

  const inboxRun = await req('/knowledge/collector/run', { method: 'POST', token, body: { source: 'inbox', autoPublish: true } })
  const ir = inboxRun?.data || {}
  check('投稿箱采集：新增 1 篇、切片≥2、自动发布并完成向量化',
    inboxRun?.code === 200 && ir.result === 'OK' && ir.fetched >= 1 && ir.inserted === 1 && ir.failed === 0
    && ir.chunks >= 2 && ir.published === 1 && ir.vectorized === ir.chunks,
    `fetched=${ir.fetched} inserted=${ir.inserted} chunks=${ir.chunks} published=${ir.published} vectorized=${ir.vectorized}`)

  const inboxDocs = await sql(
    "SELECT id::text, review_status, status, parse_status, chunk_count, category_id, source, publisher " +
    'FROM medical_document WHERE title=$1', [title])
  const inboxDoc = inboxDocs[0]
  check('投稿箱条目入库字段正确（标题/来源/分类/审核/发布/切片数）',
    !!inboxDoc && inboxDoc.review_status === 'APPROVED' && inboxDoc.status === 'PUBLISHED'
    && inboxDoc.parse_status === 'PARSED' && inboxDoc.chunk_count >= 2 && inboxDoc.category_id != null
    && inboxDoc.source === '采集链路验证',
    inboxDoc ? `id=${inboxDoc.id} chunks=${inboxDoc.chunk_count} source=${inboxDoc.source}` : 'no row')
  const inboxTags = await sql(
    'SELECT count(*)::int AS cnt FROM medical_document_tag WHERE document_id=$1', [inboxDoc?.id])
  check('投稿箱条目标签解析并绑定（采集验证 + 痛风）', (inboxTags[0]?.cnt || 0) >= 2, `tags=${inboxTags[0]?.cnt}`)
  const inboxChunks = await sql(
    "SELECT count(*)::int AS cnt, bool_or(content LIKE '%' || $2 || '%') AS has_marker FROM medical_chunk WHERE document_id=$1",
    [inboxDoc?.id, marker])
  check('投稿箱条目按章节切片且正文含验证标记', inboxChunks[0]?.cnt >= 2 && inboxChunks[0]?.has_marker === true,
    `chunks=${inboxChunks[0]?.cnt} marker=${inboxChunks[0]?.has_marker}`)

  const inboxRun2 = await req('/knowledge/collector/run', { method: 'POST', token, body: { source: 'inbox', autoPublish: true } })
  const ir2 = inboxRun2?.data || {}
  check('投稿箱重复采集幂等（同一文件第二次 inserted=0、skipped≥1）',
    inboxRun2?.code === 200 && ir2.inserted === 0 && ir2.skipped >= 1, `inserted=${ir2.inserted} skipped=${ir2.skipped}`)

  const searchHit = await waitFor(async () => {
    const r = await req(`/knowledge/rag/search?question=${encodeURIComponent('痛风急性发作期间应避免饮酒')}&topK=5`, { token })
    const hits = Array.isArray(r?.data) ? r.data : []
    return hits.some((h) => h.documentTitle === title) ? hits : null
  }, 15000, 1000)
  check('投稿箱新条目自动同步 ES 并可被 RAG 检索命中（BM25/kNN）',
    !!searchHit, searchHit ? searchHit.filter((h) => h.documentTitle === title).map((h) => `${h.chunkId}:${h.score}`).slice(0, 2).join(',') : 'not hit')

  // 清理：下线 → 删除（走业务事件同步删除 ES 副本）→ 删除投稿箱文件
  if (inboxDoc) {
    const off = await req(`/knowledge/document/${inboxDoc.id}/offline`, { method: 'POST', token, body: { reason: '采集验收清理' } })
    const del = await req(`/knowledge/document/${inboxDoc.id}`, { method: 'DELETE', token })
    check('投稿箱测试文档已清理（下线→删除，SQL 行消失）',
      off?.code === 200 && del?.code === 200
      && (await sql('SELECT 1 FROM medical_document WHERE id=$1', [inboxDoc.id])).length === 0,
      `offline=${off?.code} delete=${del?.code}`)
  }
  try { fs.unlinkSync(filePath) } catch (_) { /* 已删除 */ }
  const cleaned = await waitFor(async () => {
    const [es, pg] = [await esCount(), await pgEligible()]
    const esDoc = await waitFor(async () => {
      const r = await req(`/knowledge/rag/search?question=${encodeURIComponent('痛风急性发作期间应避免饮酒')}&topK=5`, { token })
      return !(Array.isArray(r?.data) ? r.data : []).some((h) => h.documentTitle === title)
    }, 5000, 500)
    return es === pg && esDoc ? { es, pg } : null
  }, 20000, 1000)
  check('清理后 ES 与 PG 再次一致且测试条目不再命中', !!cleaned,
    cleaned ? `ES=${cleaned.es} PG=${cleaned.pg}` : `ES=${await esCount()} PG=${await pgEligible()}`)

  // ---------- 7. 异常与状态汇总 ----------
  const badSource = await req('/knowledge/collector/run', { method: 'POST', token, body: { source: 'no-such-source' } })
  check('未知数据源返回业务错误（不抛 500、不残留 running 锁）',
    badSource?.code !== 200 && String(badSource?.message || '').includes('数据源不存在或未启用'), `code=${badSource?.code}`)

  const st1 = await req('/knowledge/collector/status', { token })
  check('collector/status：lastResult=OK、已采集文档数≥22、running=false',
    st1?.code === 200 && st1.data?.lastResult === 'OK' && st1.data?.collectedDocuments >= 22 && st1.data?.running === false
    && !!st1.data?.lastRunTime,
    `lastResult=${st1.data?.lastResult} docs=${st1.data?.collectedDocuments} lastInserted=${st1.data?.lastInserted} lastSkipped=${st1.data?.lastSkipped}`)

  console.log(`\n[verify-collector] 汇总: PASS=${pass} FAIL=${fail}`)
  process.exit(fail > 0 ? 1 : 0)
})().catch((e) => {
  console.error('[verify-collector] 脚本异常:', e)
  process.exit(1)
})
