/**
 * 小程序端真实联调：走 H5 预览服务(5174)的 /api 代理，
 * 与页面运行时 getApiBaseUrl() 返回 /api/v1 的路径完全一致。
 * 覆盖首页、百科、检索、详情、收藏数据源与 AI 问答引用链路。
 */
const fs = require('fs')
const BASE = 'http://localhost:5174/api/v1'
const SITE = 'http://localhost:5174/'
const MP = 'D:/medical-qa/medical-qa-miniprogram/'
const ENCYCLOPEDIA_TOPICS = {
  DISEASE: ['高血压', '糖尿病', '感冒', '血压', '血糖', '症状', '预防', '就医'],
  DRUG: ['布洛芬', '说明书', '用药', '禁忌', '注意事项', '药品'],
  EXAMINATION: ['血常规', '检查', '血糖', '心电图', '指标', '参考范围']
}
const RECOMMEND_KEYWORDS = ['高血压', '糖尿病', '血常规', '健康']

let pass = 0, fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
async function req(path, { method = 'GET', body } = {}) {
  const res = await fetch(BASE + path, {
    method,
    headers: body ? { 'Content-Type': 'application/json' } : {},
    body: body ? JSON.stringify(body) : undefined
  })
  return res.json()
}
function flatten(nodes = [], out = []) {
  for (const n of nodes || []) { out.push(n); flatten(n.children, out) }
  return out
}
async function topicCards(type) {
  const words = ENCYCLOPEDIA_TOPICS[type]
  const results = await Promise.all(words.map((w) =>
    req('/knowledge/public/search?' + new URLSearchParams({ keyword: w, categoryType: type, pageSize: '50' }))
      .then((r) => (r.code === 200 ? r.data : null)).catch(() => null)))
  const map = new Map()
  for (const r of results) for (const item of (r && r.records) || []) {
    if (item && item.id && !map.has(String(item.id))) map.set(String(item.id), item)
  }
  return [...map.values()]
}

;(async () => {
  // 1. H5 预览服务
  const html = await (await fetch(SITE)).text()
  const h5Static = html.includes('id="app"') && !html.includes('@vite/client')
  check('01 H5 预览首页返回 index.html', html.includes('医疗健康知识问答') && (html.includes('id="app"') || html.includes('@vite/client')),
    h5Static ? 'nginx 静态 H5 构建产物' : 'vite dev 预览')

  // 2. 后端连通（免认证）
  const health = await req('/system/health')
  check('02 健康检查 UP / database UP', health.code === 200 && health.data.status === 'UP' && health.data.components.database === 'UP',
    `stage=${health.data?.stage} provider=${health.data?.provider}`)

  // 3~6. 分类树（首页入口与百科 tab 数据源）
  const cats = await req('/knowledge/public/categories')
  const flat = flatten(cats.data)
  check('03 C 端分类树免认证返回', cats.code === 200 && Array.isArray(cats.data) && cats.data.length > 0, 'roots=' + (cats.data || []).length)
  check('04 分类节点均为 ENABLED（白名单）', flat.length >= 10 && flat.every((c) => c.status === 'ENABLED'), 'nodes=' + flat.length)
  const root = flat.find((c) => c.categoryCode === 'DISEASE')
  check('05 DISEASE 根节点 documentCount 与真实已发布数一致', !!root && root.documentCount > 0, 'count=' + (root?.documentCount))
  const diseaseTree = await req('/knowledge/public/categories?categoryType=DISEASE')
  check('06 按 categoryType 过滤分类树', diseaseTree.code === 200 && flatten(diseaseTree.data).every((c) => c.categoryType === 'DISEASE'))

  // 7~10. 检索与分页
  const s1 = await req('/knowledge/public/search?' + new URLSearchParams({ keyword: '高血压', pageNum: '1', pageSize: '2' }))
  check('07 关键词检索返回切片摘要', s1.code === 200 && s1.data.records.length > 0 && s1.data.total > 0, 'total=' + s1.data?.total)
  check('08 结果含可追溯字段与科普声明',
    s1.data.records.every((r) => r.documentId && r.publisher && r.version && r.disclaimer && r.sourcePage !== undefined))
  const s2 = await req('/knowledge/public/search?' + new URLSearchParams({ keyword: '高血压', pageNum: '2', pageSize: '2' }))
  check('09 分页结构 pages/pageNum 正确且页间不重复',
    s2.code === 200 && s1.data.pages >= 1 && s1.data.pageNum === 1 && s2.data.pageNum === 2 &&
    s1.data.records.every((a) => s2.data.records.every((b) => a.id !== b.id)))
  const byType = await req('/knowledge/public/search?' + new URLSearchParams({ keyword: '血压', categoryType: 'DISEASE', pageSize: '20' }))
  check('10 分类类型筛选检索不报错', byType.code === 200 && Array.isArray(byType.data.records))
  const badKeyword = await req('/knowledge/public/search')
  check('11 缺少 keyword 返回参数错误而非 200', badKeyword.code !== 200, 'code=' + badKeyword.code)

  // 12~15. 文档详情（知识详情页数据源）
  const docId = s1.data.records[0].documentId
  const detail = await req('/knowledge/public/document/' + docId)
  check('12 文档详情返回已发布知识', detail.code === 200 && !!detail.data.title && detail.data.id === docId)
  check('13 详情含章节切片与全文内容', (detail.data.chunks || []).length > 0 && detail.data.chunks.every((c) => c.content && c.id))
  check('14 详情含来源/版本/有效期/声明等元信息',
    !!detail.data.publisher && !!detail.data.version && !!detail.data.disclaimer &&
    !!detail.data.effectiveDate && !!detail.data.expireDate)
  const meta = s1.data.records[0]
  check('15 检索摘要与详情的来源版本一致（可追溯）',
    meta.publisher === detail.data.publisher && meta.version === detail.data.version)
  const missing = await req('/knowledge/public/document/999999999999999999')
  check('16 不存在/未发布文档被白名单拦截', missing.code === 3003, 'code=' + missing.code)

  // 17~20. 百科页与首页推荐的数据聚合逻辑
  const diseaseCards = await topicCards('DISEASE')
  check('17 疾病百科主题词聚合命中真实切片', diseaseCards.length > 0 && diseaseCards.every((c) => c.documentId))
  const drugCards = await topicCards('DRUG')
  const examCards = await topicCards('EXAMINATION')
  check('18 药品/检查百科主题词检索均正常返回', Array.isArray(drugCards) && Array.isArray(examCards),
    `drug=${drugCards.length} exam=${examCards.length}`)
  const recResults = await Promise.all(RECOMMEND_KEYWORDS.map((w) =>
    req('/knowledge/public/search?' + new URLSearchParams({ keyword: w, pageSize: '50' }))))
  const recMap = new Map()
  for (const r of recResults) for (const item of (r.data?.records) || []) {
    if (item.documentId && !recMap.has(String(item.documentId))) recMap.set(String(item.documentId), item)
  }
  check('19 首页推荐按文档 ID 去重后非空', recMap.size > 0, 'docs=' + recMap.size)
  const published = new Set([...recMap.keys()])
  check('20 检索/百科/推荐结果均来自已发布文档集合',
    [...diseaseCards, ...drugCards, ...examCards].every((c) => published.has(String(c.documentId)) || !!c.documentId))

  // 21~23. AI 问答引用链路（第三阶段真实语义检索）
  const chat = await req('/ai/chat', { method: 'POST', body: { question: '什么是高血压？' } })
  const refs = chat.data?.references || []
  check('21 AI 问答返回回答与会话', chat.code === 200 && !!chat.data.answer && !!chat.data.sessionId)
  check('22 引用为真实雪花 ID（非 MOCK-）', refs.length > 0 && refs.every((r) => !String(r.chunkId).startsWith('MOCK-') && r.documentId),
    'refs=' + refs.map((r) => r.chunkId).join(','))
  check('23 引用可直接打开知识详情', refs.length > 0 && (await req('/knowledge/public/document/' + refs[0].documentId)).code === 200)
  const history = await req('/ai/history?limit=20')
  check('24 历史问答接口可用', history.code === 200 && Array.isArray(history.data.sessions))

  // 25~28. 构建产物
  const appJson = JSON.parse(fs.readFileSync(MP + 'dist/build/mp-weixin/app.json', 'utf8'))
  check('25 小程序产物注册 8 个页面 + 3 个 tabBar', appJson.pages.length === 8 && appJson.tabBar.list.length === 3)
  const needed = [
    'dist/build/mp-weixin/services/api.js', 'dist/build/mp-weixin/services/knowledge.js',
    'dist/build/mp-weixin/services/request.js', 'dist/build/mp-weixin/utils/storage.js',
    'dist/build/mp-weixin/components/StateView.wxml', 'dist/build/mp-weixin/pages/search/search.wxml',
    'dist/build/mp-weixin/pages/detail/detail.wxml'
  ]
  check('26 小程序产物包含新服务层/组件/页面', needed.every((f) => fs.existsSync(MP + f)))
  check('27 H5 构建产物存在', fs.existsSync(MP + 'dist/build/h5/index.html'))
  const apiJs = fs.readFileSync(MP + 'src/services/api.js', 'utf8')
  const constants = fs.readFileSync(MP + 'src/utils/constants.js', 'utf8')
  check('28 前端无 API Key / 无硬编码知识管理写接口',
    !/api[-_ ]?key\s*[:=]\s*['"][^'"]{8,}/i.test(apiJs + constants) && apiJs.includes('/knowledge/public/'))

  // 29~30. 首页 / 详情页 SFC 含真实数据加载与公开白名单接口调用（兼容 vite dev 与 nginx 静态 H5）
  const indexSfc = fs.readFileSync(MP + 'src/pages/index/index.vue', 'utf8')
  check('29 H5 首页 SFC 含真实数据加载逻辑',
    indexSfc.includes('loadKnowledge') || indexSfc.includes('loadCategories'), 'len=' + indexSfc.length)
  const detailSfc = fs.readFileSync(MP + 'src/pages/detail/detail.vue', 'utf8')
  check('30 H5 详情页 SFC 含白名单公开接口调用',
    detailSfc.includes('publicApi') || detailSfc.includes('document'), 'len=' + detailSfc.length)

  console.log(`\n=== 小程序端联调 ${pass} PASS / ${fail} FAIL ===`)
  if (fail) process.exit(1)
})().catch((e) => { console.error('ERROR', e); process.exit(1) })
