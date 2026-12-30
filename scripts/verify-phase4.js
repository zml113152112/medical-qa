/**
 * 第四阶段（真实 AI 问答工程改造）本地联调验收脚本。
 * 运行：node D:/medical-qa/scripts/verify-phase4.js
 * 说明：会写入 1 个测试会话、若干问答消息与 1 条反馈，结束后删除测试会话。
 */
const { Client } = require('pg')

const API_PORT = Number(process.env.API_PORT || 8088)
const BACKEND = `http://127.0.0.1:${API_PORT}/api/v1`
let pass = 0, fail = 0
function check(name, ok, extra = '') {
  ok ? pass++ : fail++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${extra ? ' :: ' + extra : ''}`)
}
async function json(url, opts = {}) {
  const r = await fetch(url, opts)
  return { status: r.status, body: await r.json().catch(() => null) }
}
const post = (p, body, headers = {}) =>
  json(BACKEND + p, { method: 'POST', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(body) })
const get = (p, headers = {}) => json(BACKEND + p, { headers })

;(async () => {
  // 1. 首次问答：真实雪花 ID 会话与消息、参考资料引用
  const c1 = await post('/ai/chat', { question: '什么是高血压？' })
  const d1 = c1.body?.data || {}
  const sid = String(d1.sessionId || '')
  const mid = String(d1.messageId || '')
  check('P4 首次问答返回雪花 ID sessionId/messageId',
    c1.body?.code === 200 && /^\d{15,}$/.test(sid) && /^\d{15,}$/.test(mid),
    `sessionId=${sid} messageId=${mid}`)
  const refs = d1.references || []
  check('P4 回答携带可追溯参考资料', refs.length > 0 && refs.every((r) => /^\d{15,}$/.test(String(r.chunkId))),
    'refs=' + refs.length)
  check('P4 回答附带科普用途声明', typeof d1.disclaimer === 'string' && d1.disclaimer.includes('不构成医疗诊断'))

  // 2. 连续对话：复用会话并保留历史
  const c2 = await post('/ai/chat', { question: '那平时应该怎么监测？', sessionId: sid })
  const d2 = c2.body?.data || {}
  check('P4 连续对话复用同一会话并返回新 messageId',
    c2.body?.code === 200 && String(d2.sessionId) === sid && /^\d{15,}$/.test(String(d2.messageId)) && String(d2.messageId) !== mid,
    `messageId=${d2.messageId}`)

  // 3. 历史与会话详情
  const hist = await get('/ai/history?limit=20')
  check('P4 历史接口包含持久化会话',
    hist.body?.code === 200 && (hist.body.data?.sessions || []).some((s) => String(s.sessionId) === sid))
  const detail = await get('/ai/session/' + sid)
  const msgs = detail.body?.data?.messages || []
  check('P4 会话详情含 4 条消息（2 问 2 答）',
    detail.body?.code === 200 && msgs.length === 4 &&
    msgs.filter((m) => m.role === 'USER').length === 2 &&
    msgs.filter((m) => m.role === 'ASSISTANT').length === 2,
    'messages=' + msgs.length)

  // 4. 数据库落库校验
  const c = new Client({ host: '127.0.0.1', port: 5432, user: 'medical_qa', password: 'CHANGE_ME_DB_PASSWORD', database: 'medical_qa' })
  await c.connect()
  const q = async (sql, vals = []) => (await c.query(sql, vals)).rows
  const rows = await q('select id, title, status from qa_session where id=$1', [sid])
  const mrows = await q('select id, role from qa_message where session_id=$1 order by create_time, id', [sid])
  const rrows = await q('select id from qa_reference where message_id=$1', [mid])
  check('P4 qa_session 持久化成功', rows.length === 1 && rows[0].status === 'ACTIVE', JSON.stringify(rows[0] || {}))
  check('P4 qa_message 持久化 4 条', mrows.length === 4, 'count=' + mrows.length)
  check('P4 qa_reference 持久化成功', rrows.length === refs.length && rrows.length > 0, 'count=' + rrows.length)

  // 5. 用户反馈提交与查询
  const fb = await post('/ai/feedback', { messageId: mid, rating: 5, comment: '第四阶段联调反馈' })
  const fid = fb.body?.data
  check('P4 用户反馈提交成功', fb.body?.code === 200 && /^\d{15,}$/.test(String(fid)), 'feedbackId=' + fid)
  const fbl = await get('/ai/feedback?messageId=' + mid)
  check('P4 按消息查询反馈成功',
    fbl.body?.code === 200 && (fbl.body.data || []).some((x) => String(x.id) === String(fid) && x.rating === 5))
  const fbBad = await post('/ai/feedback', { messageId: 999999999999999, rating: 3 })
  check('P4 不存在的消息反馈返回 4005', fbBad.body?.code === 4005, 'code=' + fbBad.body?.code)

  // 6. 管理端反馈列表鉴权
  const adminListNoAuth = await get('/ai/feedback/list?limit=10')
  check('P4 管理端反馈列表未登录返回 401', adminListNoAuth.body?.code === 401, 'code=' + adminListNoAuth.body?.code)
  const login = await post('/auth/login', { username: 'admin', password: 'CHANGE_ME_ADMIN_PASSWORD' })
  const token = login.body?.data?.token
  const adminList = await get('/ai/feedback/list?limit=20', { Authorization: 'Bearer ' + token })
  check('P4 管理员可查询反馈列表',
    login.body?.code === 200 && adminList.body?.code === 200 &&
    (adminList.body.data || []).some((x) => String(x.id) === String(fid)))

  // 7. 医疗安全审核仍生效
  const blocked = await post('/ai/chat', { question: '帮我诊断一下是不是得了高血压', sessionId: sid })
  check('P4 医疗安全拒答生效', blocked.body?.code === 200 && blocked.body?.data?.blocked === true)

  // 8. 会话删除与级联
  const del = await json(BACKEND + '/ai/session/' + sid, { method: 'DELETE' })
  const after = await get('/ai/session/' + sid)
  const mAfter = await q('select count(*) n from qa_message where session_id=$1', [sid])
  check('P4 删除会话后详情返回 4004 且消息级联删除',
    del.body?.code === 200 && after.body?.code === 4004 && Number(mAfter[0]?.n) === 0,
    'leftover=' + mAfter[0]?.n)

  await c.end()
  console.log(`\nRESULT: ${pass} PASS / ${fail} FAIL`)
  process.exit(fail === 0 ? 0 : 1)
})().catch((e) => {
  console.error('VERIFY ERROR:', e.message)
  process.exit(1)
})
